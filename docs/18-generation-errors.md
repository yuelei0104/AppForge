# 生成失败诊断

生成失败不再只返回一句通用错误。失败任务在临时工作区清理前会保存一份结构化诊断，前端显示分类、原因、处理建议，以及本次失败工作区中可校验的源码位置和代码片段。

## 字段

| 字段 | 说明 |
| --- | --- |
| `taskId` | 本次生成任务的编号；与 `app.generationToken` 对应，清理后仍可使用 |
| `category` | `SOURCE`、`DEPENDENCY`、`MODEL`、`ENVIRONMENT`、`UNKNOWN` |
| `code` | 稳定错误码，例如 `SOURCE_SYNTAX_ERROR`、`DEPENDENCY_MISSING` |
| `stage` | 当前主要使用 `MODEL` 与 `BUILD`；运行时已不再执行安装依赖阶段 |
| `message` | 可直接展示的脱敏原因 |
| `file`、`line`、`column` | 可选的源码定位；行号或列号无法校验时为空 |
| `snippet` | 从本次失败工作区读取的片段，仅在有可校验行号时返回 |
| `retryable` | 是否适合重试；不等于允许自动修复源码 |
| `suggestion` | 面向用户的处理建议 |

## 分类规则

分类按根因而不是关键词：`./pages/HomePage.vue` 等相对或 `@/` 导入无法解析属于 `SOURCE`；`lodash/debounce` 等裸包名无法解析属于 `DEPENDENCY`。当前模板固定依赖并预装进构建镜像，因此依赖错误会建议移除或替换包，而不是让平台自动安装。

模型错误包括鉴权、余额、限流、超时、网络、内容拦截和输出截断。环境错误包括 Docker 服务不可用、固定镜像缺失、构建超时、内存不足和工作区入口缺失。Docker 构建日志无法匹配任何规则时返回 `UNKNOWN / BUILD_UNKNOWN`，消息为“暂未识别的构建错误”，并保留任务编号。

用户主动取消仍是任务状态 `STOPPED`，不会生成结构化错误、错误卡片或自动修复任务。失败会保留上一成功版本，源码、预览、部署和导出的旧版本不受影响。

## 证据与访问

- 结构化错误、脱敏的日志摘录和完整日志在失败时持久化；记录发生在构建工作区清理之前。
- 构建日志经过敏感值脱敏和长度限制。完整日志单独保存，默认保留 7 天，过期由定时任务清理。
- `GET /api/app/generation-error/latest?appId=...` 只允许应用所有者或管理员访问，返回最新的结构化错误。
- `GET /api/app/generation-error/log?appId=...&taskId=...` 只允许应用所有者或管理员访问完整日志；日志过期或不存在时返回错误。
- 这些接口使用应用管理权限，不随公开预览放行。

## 配置

| 配置 | 环境变量 | 默认值 |
| --- | --- | --- |
| `appforge.generation-error.log-retention-days` | `APPFORGE_GENERATION_LOG_RETENTION_DAYS` | `7` |
| `appforge.generation-error.max-log-chars` | `APPFORGE_GENERATION_LOG_MAX_CHARS` | `500000` |
| `appforge.generation-error.excerpt-chars` | `APPFORGE_GENERATION_LOG_EXCERPT_CHARS` | `12000` |

## 实现位置

- `workspace/error/BuildLogParser`：解析固定镜像的 Vite/Rollup 日志，校验路径和行号、列号，读取本次失败工作区的片段。
- `workspace/error/GenerationFailureResolver`：归类模型和环境异常，避免无法判断时硬分类。
- `workspace/error/GenerationErrorService`：脱敏保存、最新错误查询、完整日志保留期限和清理。
- `workspace/AppGenerationService`：在 `doFinally` 关闭工作区之前完成诊断与保存，并把结构化错误附在失败信号上。
- `workspace/vue/VueProjectBuilder`：非零退出、Docker CLI 异常和构建超时的统一入口。
- 前端 `GenerationErrorCard.vue`：分类、错误码、源码位置、代码片段、建议、任务编号和缺失定位原因。

## 测试

- `BuildLogParserTest` 使用固定镜像实际产生的 Vue 语法、错误相对路径、缺少第三方包日志。
- `GenerationFailureResolverTest` 覆盖模型鉴权失败、输出截断、Docker 不可用、构建超时和未知业务错误。
- `GenerationErrorServiceTest` 覆盖脱敏、结构化查询、完整日志访问边界和过期清理。
- `AppWorkspaceTest`、`VueProjectTest` 覆盖结构化错误 SSE、任务编号、任务取消不生成错误记录，以及失败后旧版本仍然可用。
- 前端 `generationError.test.ts` 覆盖结构化 SSE 字段校验；`GenerationErrorCard.vue` 在页面中显示错误卡片。
