# 第 9 周稳定性修复与 P0 重验报告

验收执行：2026-12-21（Asia/Shanghai）
上一验收基线：`ab42f16`（第 8 周最终提交）
最终验收提交：本报告所在提交（以 `git log -1` 为准）

## 结论

**总体状态：阻塞。** 第 9 周关闭了三个第 8 周阻塞项：真实进程 kill/重启、页面检查 OS 资源限制、封面浏览器回归；但两账号不同 Key 和双 Provider/双模型真实并发仍然缺少真实环境凭据，P0 尚未全部通过。按门槛没有开发模板。

## 第 9 周修复

- **页面检查 OS 级资源限制（P0-08）**：Windows Job Object 限制 Chrome 进程树：768 MB 内存、50% CPU 硬上限、最多 16 个进程、关闭即终止；保留 CSP 和 allowlist 代理。完整页面检查用例在真实 Chrome 下通过。
- **封面浏览器（P0-09）**：封面渲染改为系统 Chrome headless CLI 截图，不再依赖 ChromeDriver。真实私有页面截图和真实构建的 Vue 工程截图均通过。
- **真实进程验收（P0-05）**：启动独立第二 JVM（8124，短租约）配合主 JVM（8123，共用 MySQL 与版本目录）；完成真实跨实例取消和 force-kill 后租约过期接管。

## 逐项结果

| 编号 | 验收项 | 结果 | 证据与说明 |
| --- | --- | --- | --- |
| P0-01 | 真实 MySQL：同应用并发认领 | **通过** | 第 8 周已验证；第二请求返回 `code=50001，“该应用正在生成，请先停止”`。 |
| P0-02 | 两账号、不同 Key 并发隔离 | **阻塞** | 当前环境只有一个账号和一组可用 Key（本地 Provider 配置只有一个非空不同 Key）。不能将 BYOK 受控测试折算为真实双账号通过。 |
| P0-03 | 两模型/双 Provider 真实并发 | **阻塞** | 没有第二个真实 Provider Key；未为验收新增 Provider。 |
| P0-04 | 受控并发、租约、取消、清理、提交边界 | **通过** | `Week7WorkspaceConsistencyTest` 5/5、`AppWorkspaceTest` 25/25、`VueProjectTest` 20/20。 |
| P0-05 | 真实独立 JVM、实际 kill 进程、重启恢复 | **通过** | 真实第二 JVM 上执行生成；主 JVM 发送 stop 后第二 JVM SSE 输出 `event:stopped`、DB `STOPPED`、版本不变。force-kill 第二 JVM 后等待租约过期，主 JVM 成功接管并提交 v5。见 [取消 SSE](week9/raw/cancel-secondary-a2.sse)、[取消响应](week9/raw/cancel-primary-stop2.txt)、[kill 前 SSE](week9/raw/kill-secondary-a.sse)、[恢复后 SSE](week9/raw/recovery-primary-b.sse)。 |
| P0-06 | Docker 构建资源限制 | **通过** | 真实 Docker 构建通过；`VueProjectRuntimeTest` 在 Job Object 加入后再次输出 `PAGE_CHECK_VERIFIED`。 |
| P0-07 | 页面检查 CSP、allowlist 代理、SSRF canary | **通过** | `VuePageCheckerTest` 4/4；真实 Chrome 159；canary 0 次探测。证据见 [页面检查报告](week9/raw/VuePageCheckerTest-report.txt)。 |
| P0-08 | 页面检查 OS 级内存/CPU 硬限制 | **通过** | Windows Job Object：768 MB 内存、50% CPU 硬上限、16 进程、关闭即终止；真实页面检查与真实 Docker 构建页面检查通过。非 Windows 回退为无 Job 实现，本次验收目标是 Windows 宿主。 |
| P0-09 | 封面真实浏览器 SSRF/sandbox 回归 | **通过** | Chrome CLI 替代 ChromeDriver；[native report](week9/raw/CoverChromeTest-native-report.txt) 与 [built-project report](week9/raw/CoverChromeTest-project-report.txt) 均通过；`CoverTaskTest` 18/18、`CoverWorkerTest` 3/3。 |
| P0-10 | 日志注入、脱敏、源码/日志行结构 | **通过** | 第 8 周 `GenerationLogSanitizerTest` 3/3、`GenerationErrorServiceTest` 2/2；源码和构建日志行结构保留，单行错误字段转义。 |
| P0-11 | 旧版本保护（失败/取消/清理/提交丢失） | **通过** | 受控测试通过；真实 v1–v5 均可由版本 `versionId` 导出，当前指针 v5、部署指针 0；v1–v3 导出解包逐文件哈希与第 8 周一致。见 [version-hashes.json](week9/raw/version-hashes.json)。 |
| P0-12 | 可复查原始数据 | **通过** | 见 [test-summary.md](week9/raw/test-summary.md) 及同目录报告、SSE、版本哈希、运行时日志。 |

## 剩余阻塞

1. **P0-02 两账号、不同 Key 真实并发**：需要提供第二账号及独立 Key 后才能执行。
2. **P0-03 双 Provider/双模型真实并发**：需要第二 Provider 的真实可用 Key/模型后才能执行。

模板按约定**未开发**；在 P0 全部通过前不进入模板阶段。

## 原始证据索引

- [稳定性测试汇总](week9/raw/test-summary.md)
- [真实跨实例取消 SSE](week9/raw/cancel-secondary-a2.sse)
- [真实跨实例取消响应](week9/raw/cancel-primary-stop2.txt)
- [kill 前第二 JVM SSE](week9/raw/kill-secondary-a.sse)
- [租约过期后主 JVM 恢复 SSE](week9/raw/recovery-primary-b.sse)
- [页面检查报告](week9/raw/VuePageCheckerTest-report.txt)
- [Runtime 报告](week9/raw/VueProjectRuntimeTest-report.txt)
- [封面 native 报告](week9/raw/CoverChromeTest-native-report.txt)
- [封面构建工程报告](week9/raw/CoverChromeTest-project-report.txt)
- [版本哈希与指针](week9/raw/version-hashes.json)
- [Runtime 原始日志](week9/raw/vueruntime-under-job.log.txt)
