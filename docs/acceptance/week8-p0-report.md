# 第 8 周 P0 回归与安全验收报告

验收执行：2026-12-19 晚（Asia/Shanghai）
计划最终提交：2026-12-20 09:00（Asia/Shanghai）
代码基线：`140295b`（第 7 周提交），其上包含第 8 周未提交改动
最终验收提交：本报告所在提交（以 `git log -1` 为准）

## 结论

**总体状态：阻塞。** 第 8 周 P0 没有全部通过，存在真实环境阻塞项，不能标记为完成。按约定，阻塞项留给第 9 周处理。

第 9 周修复与重验状态见 [第 9 周 P0 重验报告](week9-p0-report.md)。

已补齐并通过的关键项：真实 MySQL 同应用并发拒第二次认领、页面检查 CSP + allowlist 代理 + canary 证明、日志行结构与脱敏、受控租约/取消/清理回归、真实 Docker 构建与 Chrome 页面检查、旧版本目录和导出内容哈希记录。

## 逐项结果

| 编号 | 验收项 | 结果 | 证据与说明 |
| --- | --- | --- | --- |
| P0-01 | 真实 MySQL：同应用并发认领 | **通过** | 真实后端、本机 MySQL：第一请求进入生成并最终提交 v3；第二请求收到 `code=50001，“该应用正在生成，请先停止”`。见 [第一请求 SSE](week8/raw/real-concurrency-a.sse) 与 [第二请求](week8/raw/real-concurrency-b.txt)。 |
| P0-02 | 两账号、不同 Key 并发隔离 | **阻塞** | 当前验收环境只有账号 100 的可用会话和 Key；无法真实执行第二账号。BYOK 受控测试 13 项通过，但不能折算为真实两账号通过。 |
| P0-03 | 两模型/双 Provider 真实并发 | **阻塞** | 未提供第二个可用账号/Provider 的真实 Key；已有多 Provider 工厂与 BYOK 受控测试通过，不能证明真实供应商并发兼容。 |
| P0-04 | 受控并发、租约、取消、清理、提交边界 | **通过** | `Week7WorkspaceConsistencyTest` 5/5、`AppWorkspaceTest` 25/25、`VueProjectTest` 20/20；覆盖双服务实例、过期接管、旧任务拒绝提交、跨实例取消请求、候选/孤立目录清理。 |
| P0-05 | 真实独立 JVM、实际 kill 进程、重启恢复 | **未执行** | 当前只执行了 H2 双服务实例和真实 MySQL 同应用并发；没有进行真实进程强杀/重启/独立 JVM 租约验收。 |
| P0-06 | Docker 构建资源限制 | **通过** | `VueProjectRuntimeTest` 真实 Docker 构建通过；构建器配置 `--memory 512m`、`--cpus 1`、`--pids-limit 128`、`--read-only`、`--cap-drop ALL`、构建命令使用 `--network none`。 |
| P0-07 | 页面检查网络隔离、CSP、SSRF canary | **通过** | `VuePageCheckerTest` 4/4；真实 Chrome 159、允许列表代理只允许本次检查服务；canary 收到 0 次对外/其他 loopback 端口/重定向目标探测。真实 Docker+Chrome 页面检查输出 `PAGE_CHECK_VERIFIED`。 |
| P0-08 | 页面检查 host Chrome 的 OS 级内存/CPU 硬限制 | **阻塞** | 已加 CSP、allowlist 代理、15 秒进程超时、V8 `--max-old-space-size=256`、renderer 进程数 2；host Chrome 仍未运行在 cgroup/Job Object 等 OS 级资源限制内。 |
| P0-09 | 封面渲染真实浏览器 SSRF/sandbox 回归 | **未执行** | `CoverTaskTest` 18/18 通过；本机 ChromeDriver 157 与 Chrome 159 不兼容，未完成真实 ChromeDriver 回归。 |
| P0-10 | 日志注入、脱敏、源码/日志行结构 | **通过** | `GenerationLogSanitizerTest` 3/3、`GenerationErrorServiceTest` 2/2；日志保留行结构，移除 ANSI/控制序列并脱敏，写入单行错误字段时转义换行；源码片段不统一删 CR/LF。 |
| P0-11 | 旧版本保护（失败/取消/清理/提交丢失） | **通过** | 受控测试 `Week7WorkspaceConsistencyTest`、`AppWorkspaceTest`、`VueProjectTest` 全覆盖。真实 SQL 记录当前版本 v3、部署版本 0、状态 OFFLINE；v1/v2/v3 的导出 ZIP 均解包并记录每文件 SHA-256，见 [version-hashes.json](week8/raw/version-hashes.json)。 |
| P0-12 | 可复查原始数据 | **通过** | 自动化测试原始输出见 [backend-security-tests.log.txt](week8/raw/backend-security-tests.log.txt)，汇总见 [test-summary.md](week8/raw/test-summary.md)，版本导出哈希见 [version-hashes.json](week8/raw/version-hashes.json)。 |

## 旧版本原始数据

测试应用 `491148936862564352` 当前状态（验收时）：

- `currentVersion=3`、`deployedVersion=0`、`deploymentStatus=OFFLINE`、`generationStatus=SUCCEEDED`
- 版本清单：v1 `e8306fd5-fbab-11f1-b52a-10ffe04bab14`；v2 `18173f20-77b8-4dec-a0f8-7406d0ce253e`；v3 `be9b886d-ec22-4da8-b4a7-15b81a856ecc`
- 三个版本均已通过 `/app/source/download?versionId=...` 导出，ZIP 解包后逐文件 SHA-256 已记录。ZIP 文件本身不计入“源码未变”的判断。

## 阻塞项清单

1. 两账号、不同 Key 的真实并发隔离尚未执行（P0-02）。
2. 双 Provider/双模型的真实供应商兼容性并发尚未执行（P0-03）。
3. 独立 JVM/真实 kill 进程/重启恢复尚未执行（P0-05）。
4. host Chrome 页面检查缺少 OS 级内存/CPU 硬限制（P0-08）。
5. 封面渲染真实 ChromeDriver 回归因驱动版本不兼容未执行（P0-09）。

## 证据索引

- [自动化测试汇总](week8/raw/test-summary.md)
- [自动化测试原始日志](week8/raw/backend-security-tests.log.txt)
- [真实 MySQL 并发第一请求](week8/raw/real-concurrency-a.sse)
- [真实 MySQL 并发第二请求拒绝](week8/raw/real-concurrency-b.txt)
- [版本清单、指针、导出解包文件哈希](week8/raw/version-hashes.json)

状态用语：通过、失败、阻塞、未执行、不适用。表中注明“受控测试”的通过项不等同于真实环境验收通过。
