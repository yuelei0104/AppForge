# 第二周期：DeepSeek BYOK 模型入口盘点

## 状态与基线

- 状态：**入口盘点完成，业务代码尚未改造，BYOK 尚不可用。**
- 基线仓库：`yuelei0104/AppForge`。
- 基线分支：`feat/frontend-creation-workspace`。
- 基线提交：`1136168c5a185e649b8e285e504a3b79b1aac9b4`。
- 本轮工作分支：`feat/deepseek-byok`，从上述提交创建。
- 范围：单体 `appforge-backend`，配套修改 `appforge-vue`；不改微服务。
- 盘点方式：读取主代码、配置、调用方及既有测试；扫描模型构造、生成方法、直接 HTTP 请求、缓存、异步调度、异常和指标出口。
- 以下结论是该提交的静态代码检查结果，不代表真实模型、数据库、Docker 或端到端验证已经通过。用户本机未推送的修改不在本次基线内。

## 一、已确认的调用入口

以下路径除特别说明外，相对于 `appforge-backend/src/main/java/com/yuelei/appforge/`。行号对应基线提交；后续修改后以方法名为准。

| 入口 | 代码位置 | 当前行为 | BYOK 必须处理 |
| --- | --- | --- | --- |
| HTML 流式生成与修改 | `core/AiCodeGeneratorFacade.java:102` → `workspace/CancellableCodeStream.java:57,175` | 手写 JDK HTTP SSE 请求，读取全局 streaming-chat-model 配置 | 显式传入启动时凭据；不能只改 LangChain4j Bean |
| 原生多文件生成与修改 | `workspace/CancellableCodeStream.java:57` | 与 HTML 共用直接 HTTP 链路 | 全程固定同一凭据来源与版本 |
| 缺失 CSS/JS 补齐 | `workspace/CancellableCodeStream.java:77,88` | 初始输出缺文件时分别额外请求；CSS 与 JS 串行补齐 | 补齐请求继承原任务凭据，不能再次读取用户最新配置 |
| Vue 创建与修改 | `workspace/vue/VueProjectRunner.java:31,48,53` | 工厂创建流式模型，由 BudgetedStreamingModel 包装，工具多轮调用后构建 | 凭据在进入 Flux.defer 前确定，通过参数传入；工具各轮沿用同一模型实例/快照 |
| 兼容同步生成 | `core/AiCodeGeneratorFacade.java:135` | generateAndSaveCode 从按 appId 缓存的服务调用 generateHtmlCode/generateMultiFileCode | 显式凭据入口或阻止无身份的用户路径；不能静默使用平台 Key |
| 兼容流式保存 | `core/AiCodeGeneratorFacade.java:151` | generateAndSaveCodeStream 复用原生流，再解析保存 | 与普通生成保持同一凭据和异常约定 |
| 应用命名 | `workspace/AppNameService.java:32`；调用方 `service/impl/AppServiceImpl.java:155` | 注入全局 AiCodeGeneratorService，在 boundedElastic 异步调用；超时保留默认名称 | 启动命名子任务前解析凭据；更新/删除 Key 后，已启动命名不能切换来源 |
| 自动摘要与手动压缩 | `service/impl/ChatMemoryServiceImpl.java:114,130,140,219` | 注入全局摘要服务，异步 summarize；成功后可能继续调度 | 自动摘要继承触发任务的凭据快照；手动压缩在鉴权后新建快照；后续摘要批次不能偷换凭据 |
| 自动模式路由 | `service/impl/AppServiceImpl.java:787,792` → `ai/AiCodeGenTypeRoutingServiceFactory.java:26` | 先读共享路由缓存；未命中动态获取全局 prototype 路由模型；明确选模式时跳过 | BYOK 路径禁用共享路由结果缓存；显式传入凭据构建模型 |
| 平台语义安全审核 | `ai/guardrail/LlmPromptReviewer.java:43,79,99` | 无工具和记忆的独立审核器；缺省配置会回退普通 chat-model 配置；审核异常转换为固定消息 | 保持平台凭据，与用户凭据彻底分开；不可用时沿用 fail-closed，不跳过审核 |
| 意图分类/闲聊 | `service/ChatIntentService.java:49,83` | 正则与固定回复，不调用 LLM | 不增加模型调用，不为本地闲聊引入 Key 要求 |

### 扫描结论

- 当前产品存在两套模型传输机制：直接 HTTP SSE 与 LangChain4j 模型/工具调用。
- 同步、流式、reasoning 和 routing 配置均有全局凭据入口。仅替换其中一个 Bean 会遗漏调用。
- 原生 CSS/JS 补齐也是收费模型请求，必须纳入任务凭据与取消范围。
- `ChatMemoryServiceImpl.schedule` 在提交成功后再次调用 `afterConversationSaved`，凭据需要贯穿整个摘要批次链。
- `ChatIntentService` 没有调用模型，不应因为入口清单含“意图分类”就新增模型能力。
- 安全审核是平台级调用；命名失败保留默认名称不等于回退到平台模型，二者需要区分。
- 本轮不添加新的自愈能力，现有原生缺失文件补齐仅作为已有模型调用纳入 BYOK。

## 二、缓存与生命周期

| 对象 | 代码证据 | 当前边界 | 改造约定 |
| --- | --- | --- | --- |
| AI Service + MessageWindowChatMemory | `ai/AiCodeGeneratorServiceFactory.java:58,69,112,122` | 缓存键仅为 appId；模型与记忆放在同一缓存项 | 模型实例不能仅按 appId 缓存；区分用户、凭据版本和模型配置，或先按任务创建；记忆仍按应用管理，更新 Key 不能丢失对话 |
| 全局命名/摘要 Bean | `ai/AiCodeGeneratorServiceFactory.java:152,162` | 应用启动时绑定全局模型；兼容服务使用 appId=0 | 用户命名与摘要不能继续使用全局模型 Bean |
| Vue 流式模型 | `ai/AiCodeGeneratorServiceFactory.java:90` | 由 prototype Bean 动态构造，但仍读取全局 Key | prototype 本身不提供用户凭据隔离，改为显式快照构造 |
| 路由结果缓存 | `service/AiResponseCacheService.java:56,84` | 按提示词共享，命中后不调用模型 | 本期 BYOK 路径关闭共享路由结果读写 |
| 完整生成结果缓存 | `workspace/AppGenerationService.java:156,229`；`service/AiResponseCacheService.java:101,128` | 符合首次创建条件时跨应用共享 | BYOK 路径同时禁止读和写；不能只在保存时跳过 |
| 凭据缓存 | 当前无实现 | 新增缓存容易在更新/删除后留下旧 Key | 首版优先不缓存数据库凭据；运行任务持有自身快照，新任务重新解析；如引入缓存，必须验证跨实例失效 |

不要使用共享可变字段或 ThreadLocal 保存“本次用户 Key”。Reactor 切线程、命名/摘要的独立订阅和模型工具循环都必须接收显式参数。

## 三、固定的凭据解析与错误规则

1. 权限校验后，在发起任务的边界解析凭据，固定 userId、provider、credentialVersion、source 和平台固定模型配置。
2. source 为 USER 时，只能使用该用户 Key；401、余额不足、限流、超时均不得改用平台 Key。
3. 未配置或主动停用用户 Key 时，按管理员开关决定 PLATFORM 或要求配置 Key。
4. 用户凭据密文损坏、主密钥错误不能解释成“没有 Key”并兜底。
5. 配置主密钥缺失应影响凭据写入和解密；对于未配置用户 Key 的平台默认路径，不应无故中断，前提是平台凭据及审核配置有效。
6. 同一任务的补文件、多轮工具、传输重试和自动摘要批次沿用原快照。
7. 更新或删除只影响新任务；取消运行任务使用独立的取消入口，删除不代表撤销供应商侧 Key。
8. 任务状态事件仅携带 source、provider、凭据版本等非秘密信息；不得在事件中序列化凭据对象。
9. 安全审核使用独立平台配置，不经过用户凭据解析器。
10. 测试连接固定平台地址、只发一次最小请求，无自动重试，返回固定错误类别；测试不自动保存 Key，保存不偷偷重复测试。

### 接入边界

- 生成：AppServiceImpl 在权限校验后建立快照，并传给 AppGenerationService → Facade / VueProjectRunner。
- 创建：在命名/自动路由启动前解析配置；即使模型名称生成失败，也不能悄悄切换费用承担方。
- 摘要：手动压缩是独立用户任务；生成成功触发的自动摘要继承该生成任务的快照。
- 旧的无用户参数公共方法要明确为内部兼容入口，用户 HTTP 路径不得借此绕过 BYOK；不能通过“凭据为空就兜底”保留隐式平台消费。
- 公共页面、作品预览、下载和本地规则闲聊不需要模型凭据，不应扩大鉴权/收费边界。

## 四、泄露与可观测性出口

| 出口 | 静态证据 | 必须调整/验证 |
| --- | --- | --- |
| 同步模型请求/响应日志 | `config/AiHttpClientConfig.java:36,37` 硬编码 logRequests/logResponses=true | 必须改代码，单改 YAML 不足以关闭；凭据模型不得生成包含 Key 的 toString |
| starter/prototype 模型日志 | `application.yml` 四组模型均开启请求/响应日志，dev.langchain4j 为 DEBUG | 默认关闭；检查实际使用的所有客户端 |
| 通用异常链 | `exception/GlobalExceptionHandler.java:35,47` 记录完整异常栈 | 模型异常需先转为不携带原始响应/请求头的安全业务异常；检查 cause 链 |
| 摘要、缓存和业务异步日志 | 相关 catch/subscribe error 分支记录 Throwable | 先清理异常；不能只在最终前端响应中脱敏 |
| 模型错误指标 | `monitor/AiModelMonitorListener.java:91` → `controller/AiModelMetricsCollector.java:47,55` | 原始 errorMessage 目前作为缓存键/指标标签；改为固定错误类别，避免敏感内容和高基数 |
| SSE 错误/任务失败历史 | `workspace/AppGenerationService.java:337`；AppController 错误回调 | HTTP 和 LangChain4j 两条链路统一分类，不透传模型原始错误文本 |
| 用户配置查询 | 当前无凭据接口 | 只返回 source、掩码、启用状态、验证状态/时间及固定模型信息 |
| 前端持久化 | 当前设置页无 AI 凭据区域 | 不将 Key 写入 localStorage、URL、Pinia 持久化；保存后/离开页面清空输入 |
| API 文档与测试产物 | 新接口和模拟请求 | DTO 不接受 userId/baseUrl/model；测试断言、抓取日志和失败报告不得打印完整凭据 |

基线中四组模型 API Key 值为空，并非已发现硬编码的模型 Key。后续改为环境变量引用，并保留“禁止提交明文”的约定；不在报告中复制任何真实配置或密钥。

## 五、待实现文件范围

以下是代码边界，不代表已创建：

| 职责 | 预计位置/改动 |
| --- | --- |
| 凭据配置与 AES-GCM | 新增独立 credential 包；固定 DeepSeek 地址和平台模型；认证加密绑定用户、provider、凭据版本 |
| 凭据持久化 | 独立表，以 (user_id, provider) 唯一；密文、掩码、版本、启用/验证状态、时间；删除/重建也不能复用旧缓存版本 |
| 当前用户 API | 登录用户 GET/保存/删除/启停/测试；不接受目标用户 ID；请求对象与查询 VO 分离 |
| 模型构造和错误分类 | 用户模型工厂统一接收不可变快照；直接 HTTP 与 LangChain4j 都使用固定错误契约 |
| 生成入口 | AppServiceImpl、AppGenerationService、AiCodeGeneratorFacade、CancellableCodeStream、VueProjectRunner |
| 命名/摘要/路由 | AppNameService、ChatMemoryService/Impl、AiCodeGeneratorServiceFactory、AiCodeGenTypeRoutingServiceFactory |
| 日志与指标 | AiHttpClientConfig、其他模型配置、全局异常/异步异常处理、AiModelMonitorListener/AiModelMetricsCollector |
| 前端 | 设置页及其独立 AI 配置组件/API；任务事件展示启动时来源；凭据错误提供设置入口 |
| 数据库/文档 | 新增迁移；初始化 SQL 同步；环境变量、回退策略、错误码及人工验收手册 |
| 测试 | 加密/解密/掩码/归属、解析状态表、并发/更新/删除、全部模型入口、HTTP/工具流、审核、日志/指标脱敏、前端清空和错误展示 |

## 六、测试清单与当前运行结果

### 已有测试可复用

- `workspace/CancellableCodeStreamTest`：本机 HTTP SSE、真实连接取消。
- `workspace/NativeCodeCompletionTest`：原生 CSS/JS 补齐。
- `workspace/VueToolStreamingTest`、`workspace/VueToolHttpCancellationTest`：Vue 工具流与取消。
- `ai/AiCodeGeneratorServiceFactoryTest`、`ai/AiCodeGeneratorFacadeMemoryTest`：服务/记忆边界。
- `service/ChatConversationExtensionsTest`：摘要、历史及异步提交。
- `service/AiResponseCacheServiceTest`：路由/生成缓存。
- `ai/guardrail/LlmPromptReviewerTest`、`controller/AppControllerGuardrailTest`：审核失败关闭及 SSE。
- `service/UserAccountSettingsTest`、前端 `tests/accountSettings.test.ts`：当前用户设置模式。

### 本轮新增验收必须覆盖

- USER/PLATFORM/未配置/停用/密文损坏/缺少主密钥的解析矩阵；任何重试不切换 source。
- A/B 用户并发、同一用户并发、任务运行中更新和删除 Key：旧任务不换 Key，新任务使用新配置。
- 原生 HTML、多文件及两个补齐请求，Vue 创建/修改及多轮工具调用，同步兼容入口。
- 命名、自动路由、手动摘要、自动摘要和连续摘要批次均使用正确凭据。
- 本地闲聊不调用模型；安全审核只使用平台凭据，失效时不生成。
- USER 路径不读写共享路由/生成结果缓存；更新 Key 不丢失应用记忆。
- 跨用户读取/更新/删除/测试凭据被拒绝；错误、日志、指标和接口不出现完整 Key。
- 失败连接、取消/超时关闭传输；失败不提交版本，旧作品仍可预览。
- 前端测试/保存成功清空输入，不本地持久化秘密；来源显示与执行事件一致。
- 测试连接不是模型能力认证；真实 Key 验收只人工执行，记录正常生成和失败提示，不记录 Key。

### 当前验证记录

- 仓库已实际获取并扫描，未发现 AGENTS.md 附加约束。
- 运行环境 Java 21 可用。
- 尝试 `bash ./mvnw -v`：Wrapper 下载 Maven 3.9.9 失败；因此本次**没有成功运行 Maven 编译或默认测试**。
- 本次未启动数据库、Redis、Docker、前端，未调用付费模型；没有执行迁移。
- 后续功能提交前必须恢复依赖下载或在具备依赖的环境跑选定回归，不能将本报告视为测试通过证明。

## 七、重新估算与阶段门

| 工作 | 估算（工作日） |
| --- | --- |
| 凭据表、认证加密、解析状态表、当前用户接口 | 1–1.5 |
| 双传输链路、CSS/JS 补齐、工具多轮、命名、摘要批次、路由与缓存 | 2–2.5 |
| 设置页、任务来源展示、错误入口 | 1 |
| 并发、生命周期、审核、脱敏与既有回归 | 1.5–2 |
| 配置、迁移、文档和人工验收 | 0.5–1 |
| 合计 | **约 6–8 工作日** |

估算以本提交代码为依据，不含远端依赖不可用的等待时间、用户本机未推送改动的合并时间，也不承诺真实模型修复率或性能收益。

相对原先 5 天目标，增加主要来自：直接 HTTP 的补文件请求、摘要的连续异步调度、全局 AI Service 与应用记忆耦合、共享路由/生成缓存，以及异常进入指标标签的路径。

按已确认的约定，“盘点显著超过 5 个工作日，先同步结果再继续”，本批提交只交付盘点报告。下一阶段仍按凭据模型 → 调用链路 → 设置页面 → 测试 → 文档推进，不添加 provider、充值、任意 base URL 或其他功能。
