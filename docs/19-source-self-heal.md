# 源码自愈第一版

第 6 周只对第 5 周分类为 `SOURCE` 的错误启用自动修复。修复成功是测试结果，不是对所有源码错误的保证：固定样例最多尝试两轮；修不好时安全停止并保留旧版本。

## 闭环

`SOURCE 错误 → 保存失败快照 → 限制修改的独立工作区 → 程序校验修改 → 重新构建 → 页面加载检查 → 成功后提交；否则在预算内进入下一轮或安全停止。`

- 初始错误来自 `GenerationFailureResolver`，只有 `category=SOURCE` 才进入自愈。
- 失败工作区先保存为输入快照，再复制到独立的 `ProjectTask` 临时目录；后续修复轮次基于上一轮失败工作区继续，但始终不修改当前版本。
- 每轮最多修改 3 个文件、20,000 字符；总修复轮数强制最多 2 轮。
- 修改范围由 `ProjectTask` 在执行工具写入前校验，不依赖模型自觉。`package.json`、锁文件、`vite.config.js`、构建脚本、Docker 配置、工作区外文件都不能修改；只允许源码目录和 `index.html`。
- 每次修改都对照本轮修复前快照计算变更：先按行找公共行并跳过，再在真正变化的行块内裁剪公共前后缀，把被删除/替换的旧字符与新增/替换的新字符相加，不是只比较文件长度差；行数过大时退化为整段公共前后缀裁剪的保守上限。超限操作直接抛出工具错误、标记为策略拒绝，不进入构建。
- 模型提示中把用户请求、错误信息、代码片段和日志分隔为明确的数据区，并声明后三者是不可信数据；工具权限仍由程序控制。

## 错误指纹与停止条件

指纹格式为 `code + 相对文件路径 + 规范化核心原因`。核心原因去掉行号/列号、合并空白并转小写，不比较完整日志，也不把行号作为唯一依据。

- 下一轮与上一轮指纹相同：`SAME_ERROR_STOP`，停止。
- 下一轮出现 `DEPENDENCY`、`MODEL`、`ENVIRONMENT` 或 `UNKNOWN`：`NON_SOURCE_STOP`，停止自愈。
- 模型错误、无修改、预算限制、策略拒绝：停止并保留旧版本。
- 页面检查失败如果是页面脚本异常、缺失资源或页面未渲染，归类为 `SOURCE` 并允许在剩余轮次继续修；Chrome 不可用属于 `ENV_PAGE_CHECK_UNAVAILABLE`，不进入修复。

## 页面加载检查

在构建之后、提交版本之前执行。默认在无网络的受限 Docker 浏览器中提供刚构建的 `dist`，把错误监听脚本注入到 `<head>` 开头、位于应用脚本之前，再用容器内 Chromium 的 headless `--dump-dom --virtual-time-budget=4000` 执行页面。单路由 Chrome 最多运行 15 秒，Docker 调用最多等待 30 秒；超时属于 `ENV_PAGE_CHECK_TIMEOUT`，不进入源码自愈。需预先构建浏览器镜像，见 [隔离浏览器运行说明](../docker/page-check/README.md)。

默认 Docker 模式使用 OS 级进程/内存/CPU 限制和独立 network-none 网络空间，临时页面服务也在容器内，宿主机其他 loopback 端口不可达；容器只挂载本次生成产物 JSON，不挂载 Docker Socket、用户配置或密钥。CSP 继续作为浏览器侧限制。显式开发模式 `host` 保留旧的 allowlist 代理和 CSP，但不具备 OS 级资源硬隔离，不能用于关闭 P0-08。

检查覆盖：

- 入口页面能够加载并渲染出内容；
- `src/router/index.js` 中可静态识别的路由；每一条都实际启动一次浏览器并打开对应的 hash 路径，再检查该路径的渲染和异常（动态参数和通配路由跳过）；
- `dist/index.html` 引用的本地脚本和样式资源存在；
- 未捕获的 `error` 与 `unhandledrejection`。

这只是基础页面检查，不代表所有业务功能正确。Docker/镜像缺失时返回环境错误，不自动回退到 host；只有显式开发模式 `host` 才使用 `appforge.page-check.chrome-binary` 等系统 Chrome 配置。

## 取消、预算与证据

- 取消会传播到当前自愈工作区：取消进行中的模型流、终止构建进程、杀死 headless Chrome 进程；迟到结果不得写入或提交。测试断言取消后阻塞的修复调用在 5 秒内结束。
- 自愈修改、页面检查和提交共用原有 Vue 生成任务的整体超时；构建自身仍有 180 秒超时。
- 每轮模型输出预算默认 12,000 Token，单次回复上限 8,192 Token；另有轮数、文件和变更规模限制。
- 每次尝试在 `app_self_heal_attempt` 保存：任务、轮次、指纹、输入失败工作区快照、结果工作区快照、修改文件与字符数、耗时、模型输出 Token、结果状态和错误码。中间轮次不产生用户可见版本。
- 证据写入失败只记录服务日志并跳过该证据，不会作为修复结果返回，也不会覆盖原始构建/页面错误；修复成功与否仍由重建和页面检查决定。
- 取消后即使模型调用稍后才返回，也会在工作区检查处被丢弃，不进入构建、页面检查或版本提交。
- 新版本只在重新构建和页面检查都通过后由原有版本事务提交；失败不调用版本保存，旧版本源码、预览、导出和发布保持不变。

## 配置

| 配置 | 环境变量 | 默认值 |
| --- | --- | --- |
| `appforge.self-heal.max-rounds` | `APPFORGE_SELF_HEAL_MAX_ROUNDS` | `2`（硬上限 2） |
| `appforge.self-heal.max-changed-files` | `APPFORGE_SELF_HEAL_MAX_CHANGED_FILES` | `3` |
| `appforge.self-heal.max-changed-chars` | `APPFORGE_SELF_HEAL_MAX_CHANGED_CHARS` | `20000` |
| `appforge.self-heal.output-tokens-per-round` | `APPFORGE_SELF_HEAL_OUTPUT_TOKENS_PER_ROUND` | `12000` |
| `appforge.self-heal.max-output-tokens-per-reply` | `APPFORGE_SELF_HEAL_MAX_OUTPUT_TOKENS_PER_REPLY` | `8192` |
| `appforge.page-check.mode` | `APPFORGE_PAGE_CHECK_MODE` | `docker`；`host` 仅供开发验证 |
| `appforge.page-check.image` | `APPFORGE_PAGE_CHECK_IMAGE` | `appforge-page-check:1`（必须预先构建） |
| `appforge.page-check.chrome-binary` | `APPFORGE_PAGE_CHECK_CHROME_BINARY` | 空；仅 host 模式使用 |

## 测试

- `VueSelfHealerTest`：两轮成功、相同指纹停止、第二轮非 SOURCE 停止、轮数硬上限、策略拒绝、无修改、页面检查失败后第二轮成功、取消、文件数和变更规模限制。
- `ProjectTaskRepairPolicyTest`：同长度替换按新增+删除计数、删除和删除后新建计入预算、`package.json`/`vite.config.js`、路径穿越和符号链接写入被拒绝。
- `VuePageCheckerTest`：路由提取、资源引用检查；设置 `APPFORGE_PAGE_CHECK_TEST=1` 和 `APPFORGE_PAGE_CHECK_CHROME` 时执行真实 Chrome 的入口渲染和未捕获脚本异常检查，并验证实际打开 `/about` 路由时能捕获该路由异常。
- `DockerPageCheckTest`：默认执行隔离参数、禁止 host 回退及错误分类契约；设置 `APPFORGE_PAGE_CHECK_DOCKER_TEST=true` 后执行真实容器渲染、静态路由异常和宿主机 canary 验证。
- `VueProjectRuntimeTest`：构建两种固定镜像后，设置 `APPFORGE_DOCKER_TEST=true` 和 `APPFORGE_PAGE_CHECK_TEST=1`，对真实 Docker 构建出的 Vue 项目执行隔离页面检查。
- `VueProjectTest`：修复结果才能提交下一版本；修复失败不产生新版本并保留旧版本。
- `VueSelfHealLiveTest`（显式启用）：真实模型修复固定语法错误样例，记录轮数、耗时、Token、前后源码和版本状态；本次结果见 [真实模型验收记录](20-self-heal-acceptance.md)。
- 自愈证据使用 H2 真实事务测试；数据库迁移为 `sql/migrations/20261218_self_heal.sql`。

## 验证边界

这三类结果分别记录，不能互相替代：

1. **受控修复回归**：`VueSelfHealerTest` 用受控的修复调用、构建器和页面检查替身验证修复循环、指纹、预算、取消、证据和失败安全停止；`VueProjectTest` 验证版本提交边界。这些测试不证明真实模型一定能修好代码。
2. **真实 Docker + Chrome 构建产物检查**：`VueProjectRuntimeTest` 使用真实固定镜像和真实 Chrome 检查已通过审查的 Vue 样本；已验证真实构建和页面检查，但修复调用仍是受控替身。
3. **真实模型端到端自愈**：已执行固定语法错误样例。真实 DeepSeek 模型第一轮修复成功，记录为 1 轮、6693 ms、228 个输出 Token，修复后源码与原始样本一致，验收工作区提交 `version=1`、状态 `SUCCEEDED`。详见 [真实模型验收记录](20-self-heal-acceptance.md)。该结果只证明这个固定样例可修复，不代表所有源码错误都能修复。
