# BYOK 与多 Provider（用户自带模型 API Key）

## 范围

当前支持 **DeepSeek、千问、OpenAI** 三家 Provider。模型名称和接口地址由平台固定，用户只填写自己的 API Key。

- 每个用户在同一个 provider 下保存当前配置，表为 `user_ai_credential`，唯一约束 `(userId, provider)`。
- 用户可同时保存多家 Key，并在个人设置页显式选择“当前 Provider”；之后的生成任务使用该选择，运行中的任务继续使用启动时的快照。
- 用户启用自己的 Key 后，用户侧模型调用使用该 Key。鉴权失败、余额不足、限流等错误直接提示，**不自动跨 Provider 改用平台 Key 重试**。
- 平台兜底按 Provider 使用各自平台 Key：DeepSeek 使用现有平台 Key；千问/OpenAI 需要配置对应平台 Key 才能兜底。没有对应平台 Key 时不会悄悄切回 DeepSeek。
- 平台安全审核始终使用独立的 DeepSeek 平台凭据；审核不可用时阻止生成，不跳过审核。
- 个人额度、充值、自定义 base URL、Key 共享和计费系统不在本期范围。

## 数据与加密

迁移脚本：

- `sql/migrations/20261216_byok.sql`
- `sql/migrations/20261217_ai_providers.sql`

表：

- `user_ai_credential`：保存密文、nonce、加密版本、掩码、启用状态和版本号，按 `(userId, provider)` 唯一。
- `user_ai_preference`：保存用户当前选择的 Provider；没有记录时默认 DeepSeek。
- `system_setting`：保存管理员开关 `byok.platformFallbackEnabled`，默认开启；各 Provider 分别使用自己的平台 Key。

安全约束：

- Key 使用 AES-256-GCM 加密；主密钥必须为 Base64 编码的 32 字节随机值，由环境变量或本地忽略配置提供。
- 主密钥或密文异常时返回 `AI_CREDENTIAL_CONFIG_ERROR`，不会回退到平台 Key。
- 查询接口只返回 `sk-****abcd` 形式的掩码；完整 Key 只在用户填写时由用户主动显示。
- 保存/测试/启停/删除接口都按 Provider 隔离；不会把一家 Key 的内容返回给另一家。
- 用户 Key 的 HTTP 请求和响应日志关闭；错误翻译不附带供应商正文，不会把 Key 写入日志或错误信息。

## Provider 配置

平台固定 Base URL 和模型，默认值来自 `appforge.byok.providers.*`，可用环境变量覆盖。通用环境变量示例：

- `APPFORGE_QWEN_BASE_URL`、`APPFORGE_QWEN_MODEL`、`APPFORGE_QWEN_STREAMING_MAX_TOKENS`
- `APPFORGE_OPENAI_BASE_URL`、`APPFORGE_OPENAI_MODEL`、`APPFORGE_OPENAI_STREAMING_MAX_TOKENS`
- `APPFORGE_QWEN_PLATFORM_API_KEY`、`APPFORGE_OPENAI_PLATFORM_API_KEY`：管理员平台兜底 Key；未配置时该 Provider 不能平台兜底。

DeepSeek 继续使用现有 `langchain4j.open-ai.*` 配置（平台 Key 为 `APPFORGE_MODEL_API_KEY`）。千问使用阿里云百炼兼容接口，OpenAI 使用 OpenAI API。真实账号是否支持指定模型、流式工具调用和输出长度限制，需要在对应供应商账号下单独验收。

## 凭据解析与任务快照

任务启动时由 `AiCredentialResolver` 按用户当前选择的 Provider 解析一次 `AiCredential`：

1. 该 Provider 的用户 Key 已启用：解密并返回 `USER` 快照，带 version、Provider 和掩码。
2. 没有可用的用户 Key，且管理员兜底开关开启、该 Provider 的平台 Key 可用：返回同 Provider 的 `PLATFORM` 快照。DeepSeek 平台快照继续使用旧的共享模型 Bean；千问/OpenAI 平台快照携带平台 Key，按任务构建对应 Provider 模型。
3. 没有可用的用户 Key，且管理员兜底关闭或该 Provider 的平台 Key 未配置：返回 `AI_CREDENTIAL_REQUIRED` 或配置错误，不切换 Provider。
4. 主密钥/密文配置异常：返回配置错误，不继续生成。

快照通过方法参数显式传给后续调用，不依赖异步线程中的登录用户。运行中的任务沿用启动快照；更新、停用、删除 Key 或切换 Provider 只影响下一次启动的任务。删除 AppForge 配置不等于撤销供应商侧 Key，也不取消运行中的任务。

## 模型入口

用户侧入口全部按凭据快照中的 Provider 构造模型：

- Vue 工程创建/修改：`VueProjectRunner` → `AiCodeGeneratorServiceFactory.getStreamingChatModel(type, credential)`；
- HTML / 多文件流式生成及补齐文件：`AiCodeGeneratorFacade` → `CancellableCodeStream`；
- 应用命名：`AppNameService`；
- 聊天摘要（自动和手动压缩）：`ChatMemoryServiceImpl`；
- 应用模式路由：`AiCodeGenTypeRoutingServiceFactory`；
- 用户侧同步 AI Service（命名等）：`AiCodeGeneratorServiceFactory.createUserAiCodeGeneratorService`。

`AiModelFactory` 按 Provider 构建独立的聊天/流式模型客户端。DeepSeek 继续沿用原有请求参数；千问和 OpenAI 使用 OpenAI 兼容客户端，不发送 DeepSeek 专用参数。用户 Key 和千问/OpenAI 平台兜底调用经过 `UserChatModel` / `UserStreamingChatModel` 做脱敏错误翻译。千问/OpenAI 模型客户端不进入按用户共享缓存；DeepSeek 平台兜底继续使用旧的共享模型 Bean。

平台安全审核仍由 `LlmPromptReviewer` 使用 DeepSeek 平台 Key，不随用户当前 Provider 切换。

## 缓存规则

- 用户 Key 路径不使用模型客户端缓存，每次任务按凭据快照构建临时模型实例。
- BYOK 路径跳过 `AiResponseCacheService` 的生成结果缓存和路由缓存。
- 平台兜底路径保留生成结果和路由缓存；DeepSeek 使用旧的共享模型 Bean，千问/OpenAI 使用各自平台 Key 按任务构建模型。
- `AiCodeGeneratorServiceFactory` 原有按 `appId` 缓存继续只承载聊天记忆及平台模型服务，不保存用户 Key；用户 Key 模型不会进入该缓存。
- 运行中的任务继续使用启动快照；新任务的缓存/客户端不会命中旧 Provider 或旧 Key。

## 设置页面与测试连接

个人设置页的“模型 API Key”卡片按 Provider 展示状态：

- 保存、启停、删除和测试连接均针对具体 Provider；
- 明确点击“设为当前”才会切换下一次生成任务的 Provider；只保存 Key 不会自动切换；
- 测试连接只发送一次最小模型请求，可能消耗少量额度。它不代表流式输出、工具调用和 Vue 工程生成兼容；
- 三家模型的真实连通性、工具调用和流式生成需在对应账号下人工验收，自动化测试默认使用模拟服务。

## 自动化测试

- `ByokCredentialTest`：加密、掩码、版本更新、停用/删除、三家 Provider 自己的平台兜底、无平台 Key 时不能兜底/选择、多 Key 保存、显式选择、密文损坏、主密钥缺失、测试连接状态。
- `ModelErrorTranslatorTest`：用户 Key 与平台配置错误分类、错误正文脱敏。
- 既有 Vue、工作台、聊天记忆和安全审核测试作为回归测试。

## 已知边界

- 当前实现 `appforge-backend` 单体运行链路；`appforge-microservices` 尚未接入这套 BYOK/多 Provider 能力，拆分服务需要后续迁移。
- 千问和 OpenAI 目前只完成 Provider 适配、平台兜底逻辑和模拟回归；真实 API Key 下的流式、工具调用和 Vue 工程生成仍需人工验收。
- 千问/OpenAI 平台兜底必须先在服务端配置各自平台 Key；未配置时不能兜底。
- 不提供个人额度、充值、多 Provider 用量统计或计费系统；查看实际 Token 消耗请使用对应供应商开放平台账单。
- 应用命名、摘要等非关键后台调用失败时会沿用其原有降级行为，但不会改用其它 Provider 或平台 Key。
- 平台默认模型 Key 和 BYOK 主密钥必须通过环境变量或本地忽略配置提供，不提交到仓库。
