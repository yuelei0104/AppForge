# 源码自愈真实模型验收记录

日期：2026-12-18（Asia/Shanghai）

本次验收使用真实 DeepSeek 模型、真实固定 Docker 镜像和真实 Chrome 页面检查，运行受控自愈入口 `VueSelfHealLiveTest`。它不是模拟模型，也不是只验证命令构造。

## 固定样例

基础工程为已审查的 12 文件 Vue 样本 `vue-live-project.json`。在 `src/App.vue` 的 `<script setup>` 后注入一行语法错误：

```vue
<script setup>
const __self_heal_acceptance_broken = ;
import { ref, watch } from 'vue'
```

真实 Docker 构建失败，第 5 周解析结果为 `SOURCE / SOURCE_SYNTAX_ERROR`，随后进入自愈。修复后的 `src/App.vue` 与原始样本完全一致，即注入的破坏行被移除；其余源码未改动，12 个源码文件数量保持不变。

## 结果

| 指标 | 结果 |
| --- | --- |
| 模型 | `deepseek-flash`（真实 API） |
| 初始错误 | `SOURCE_SYNTAX_ERROR` |
| 修复轮数 | `1` |
| 第 1 轮结果 | `REPAIRED` |
| 修改文件 | `src/App.vue` |
| 变更字符 | `40` |
| 耗时 | `6693 ms` |
| 模型输出 Token | `228` |
| 页面检查 | 真实 Chrome 通过 |
| 版本事务结果 | 验收工作区通过原有版本事务提交，`version=1`、`currentVersion=1` |
| 最终生成状态 | `SUCCEEDED` |

版本状态来自验收用 H2 工作区中真实的 `AppWorkspaceService` 版本事务；不是生产数据库中的手动改状态。完整结构化结果、每轮证据和修复前后源码快照由测试写入 `appforge-backend/target/self-heal-live-evidence/`（构建产物，不提交到 Git）。

## 复现

在 `appforge-backend` 目录设置以下环境变量后执行 `mvn -q -Dtest=VueSelfHealLiveTest test`：

- `APPFORGE_SELF_HEAL_LIVE_TEST=true`
- `APPFORGE_LIVE_MODEL_API_KEY`（真实模型 Key，不写入仓库或日志）
- `APPFORGE_LIVE_MODEL_BASE_URL`（默认 `https://api.deepseek.com`）
- `APPFORGE_LIVE_MODEL_MODEL_NAME`（默认 `deepseek-flash`）
- `APPFORGE_PAGE_CHECK_CHROME`（Chrome 可执行文件路径）
- Docker 中已存在固定构建镜像 `appforge-vue-builder:20.19.0`

测试记录 `before-sources.json`、`after-sources.json` 和 `summary.json`。

## 边界

这是一份固定语法错误样例的验收结果，不代表所有源码错误都能修复。受控测试还覆盖了同指纹停止、非 SOURCE 停止、两轮上限、修改规模和文件类型限制、删除/重命名、路径穿越、证据失败、取消及迟到结果等边界；符号链接用例在 Windows 无管理员权限时由 JUnit 标记跳过，Linux CI 可执行。真实 Docker + Chrome 的构建产物检查另见 `VueProjectRuntimeTest`。
