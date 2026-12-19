# 版本原子性与任务租约（第 7 周）

第 7 周在现有单机单体上补齐版本身份、候选目录、生成租约、持久化取消和安全清理，不重写版本目录。

## 版本标识与清单

- `app_version.versionId` 是唯一 UUID；版本号 `versionNo` 仍作为展示序号，`(appId, versionNo)` 仍唯一。
- 版本目录保持 `code_versions/{appId}/v{versionNo}/`，不搬迁历史目录。
- 版本清单仍由 `app_version` 行承载：包含完整 `codeFiles` 快照、来源版本、摘要和创建时间；列表接口返回 `versionId`。
- 迁移文件：[20261219_week7_versions_leases.sql](../sql/migrations/20261219_week7_versions_leases.sql)。

## 存储前提与候选目录

本期的产品部署前提是**单机本地版本存储**：版本文件位于 `appforge.workspace-root`（默认 `tmp/`）下。数据库租约和并发在单库下验证，但**多实例共享文件存储的产品链路尚未验证**；多实例部署前必须让所有实例访问同一版本存储。

- 生成提交时先把完整文件写到 `code_candidates/{appId}/{token}/`，完整写完后再原子移动到 `code_versions/{appId}/vN/`。
- 在数据库版本行提交前，目录不会被读取：预览、导出、发布、回滚都只通过 `app_version` 查版本。
- `writeVersion` 在候选写入或提升失败时清理候选；业务代码不会原地改写已提交版本目录。
- 清理只回收没有版本行的目录和候选目录，不自动过期历史版本；历史版本仍可回滚或已发布版本仍可访问。

## 生成租约与持久化取消

`app` 新增：

- `generationToken`：唯一任务标识（已有字段）
- `generationOwner`：执行实例标识
- `leaseGeneration`：递增的租约代次
- `leaseUntil`：数据库时间判断的租约到期时间
- `cancelRequested`：跨实例的持久化取消请求

行为：

1. 认领在数据库条件更新中完成；已有 `GENERATING` 且租约未过期的任务不能被第二个任务覆盖。过期租约先判为中断，允许新任务重新开始。本期不恢复旧模型流或构建检查点。
2. 执行实例以 `leaseUntil` 为心跳续租；续租使用数据库 `NOW()`，并校验 token、租约代次、状态和取消标志。
3. 本机停止走原有取消链路；非本机请求把 `cancelRequested=1` 持久化，执行实例下一次心跳发现后终止模型流、构建和页面检查任务。
4. 版本提交事务再次检查：状态、token、租约代次、未过期、未取消、当前基础版本未变化。旧任务失去租约后不能提交版本，也不能清理新任务工作区。
5. 启动恢复只把租约已过期或没有租约的旧任务置为失败，不再无条件终止所有 `GENERATING` 任务。

租约配置：`appforge.generation.lease-seconds`（环境变量 `APPFORGE_GENERATION_LEASE_SECONDS`，默认 90 秒）。

## 接口绑定

- `GET /app/version/list`：返回每项 `versionId`；`AppVO` 同时返回 `currentVersionId`、`deployedVersionId`。
- `GET /app/version/files`：支持 `versionId`，旧 `version` 参数保留兼容。
- `GET /static/{appId}/...?versionId=...`：预览绑定指定版本；不传时使用当前版本。
- `GET /app/source/download?appId=...&versionId=...`：源码导出绑定指定版本。
- `POST /app/deploy`：请求体可带 `versionId`；发布指针写入该版本，后续生成或回滚不改变已发布版本。
- `POST /app/version/rollback`：请求体可带 `versionId`，并兼容旧 `version` 序号。
- 前端预览、源码导出、版本对比、回退、部署和代码工作区优先携带 `versionId`。

## 清理规则

- 删除应用仍通过 `app_file_cleanup` 队列重试清理全部版本和候选目录。
- `cleanOrphanFiles` 定时任务使用应用行锁串行检查：只删除没有 `app_version` 行的版本目录和候选目录；已提交版本、当前版本、已发布版本和可回滚历史版本都保留。
- 正常结束、失败和取消会关闭工程临时工作区；超过 30 分钟的孤儿 `appforge-vue-*` 临时目录由清理任务回收。
- 清理是幂等重试；历史版本自动保留，不启用保留期过期。

## 验收

`Week7WorkspaceConsistencyTest` 覆盖：

- `versionId` 唯一、旧版本按 `versionId` 读取；
- 当前版本已更新时，按 `versionId` 预览和部署仍读取旧快照；源码导出读取同一版本；
- 残留完整版本目录、半写候选目录和孤立工程临时目录可回收，已提交版本不受影响；
- 租约代次、基础版本、取消标志不匹配时提交被拒绝，重复提交不增加版本；
- 租约过期后新任务可接管，旧任务提交被拒绝；
- 另一实例写入取消请求后，执行实例的租约心跳停止正在运行的生成；
- 既有 `AppWorkspaceTest` 的版本事务、旧版本保护和 `VueProjectTest` 的提交边界回归通过。

注意：这些是单库/单机存储下的并发和故障回归；多实例产品链路仍需共享版本存储后才能标记为验证通过。
