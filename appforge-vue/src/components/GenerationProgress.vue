<script setup lang="ts">
import { computed } from 'vue'
import type { ToolProgress } from '@/utils/chatHistory'

const props = defineProps<{ items: ToolProgress[]; stopped?: boolean; active?: boolean }>()

const labels: Record<string, string> = {
  read_directory: '查看目录',
  read_file: '读取文件',
  write_file: '写入文件',
  modify_file: '修改文件',
  delete_file: '删除文件',
  prepare: '准备构建环境',
  build: '构建网站',
  guardrail: '安全检查',
  credential: '模型凭据',
}

const runningItem = computed(() => props.items.find((item) => item.state === 'RUNNING'))
const failedCount = computed(() => props.items.filter((item) => item.state === 'FAILED').length)
const changedPaths = computed(() => {
  const paths = new Set<string>()
  for (const item of props.items) {
    if (['write_file', 'modify_file', 'delete_file'].includes(item.operation)) {
      paths.add(item.path || item.id)
    }
  }
  return paths.size
})
const readCount = computed(
  () => props.items.filter((item) => item.operation === 'read_file').length,
)
const summary = computed(() => {
  if (failedCount.value) return `${failedCount.value} 个步骤失败，已保留可用版本`
  if (props.active && runningItem.value) {
    return `正在${labels[runningItem.value.operation] || '处理文件'}`
  }
  if (props.active) return '正在生成第一版'
  if (props.stopped) return `本次未完成，保留 ${changedPaths.value} 个文件变更`
  if (!changedPaths.value) return '检查完成，没有文件变更'
  return `已更新 ${changedPaths.value} 个文件`
})
const meta = computed(() => {
  const parts: string[] = []
  if (changedPaths.value) parts.push(`+${changedPaths.value} 文件`)
  if (readCount.value) parts.push(`读取 ${readCount.value} 次`)
  if (props.items.length) parts.push(`${props.items.length} 步`)
  return parts.join(' · ')
})
</script>

<template>
  <div class="generation-result" aria-live="polite">
    <div class="generation-result__head">
      <span
        class="generation-result__dot"
        :class="{
          'generation-result__dot--busy': active && !failedCount,
          'generation-result__dot--error': failedCount,
        }"
      />
      <div>
        <strong>{{ summary }}</strong>
        <small v-if="meta">{{ meta }}</small>
      </div>
      <span v-if="active" class="generation-result__live">LIVE</span>
    </div>
    <details class="generation-result__details">
      <summary>
        <span>执行记录</span>
        <small>{{ items.length }} 步 · {{ changedPaths }} 个文件</small>
      </summary>
      <div class="generation-progress" aria-label="网站生成进度">
        <details
          v-for="item in items"
          :key="item.id"
          class="tool-call"
          :class="{
            'tool-call--error': item.state === 'FAILED',
            'tool-call--busy': item.state === 'RUNNING' && !stopped,
          }"
        >
          <summary class="tool-call__summary">
            <span class="tool-call__status">
              <a-spin v-if="item.state === 'RUNNING' && !stopped" size="small" />
              <template v-else>{{
                item.state === 'SUCCEEDED' ? '✓' : item.state === 'FAILED' ? '!' : '—'
              }}</template>
            </span>
            <span class="tool-call__action">{{ labels[item.operation] || '处理文件' }}</span>
            <code v-if="item.path" class="tool-call__path">{{ item.path }}</code>
            <span
              v-if="item.addedLines != null || item.removedLines != null"
              class="tool-call__stat"
              ><b class="plus">+{{ item.addedLines ?? 0 }}</b
              ><b class="minus">-{{ item.removedLines ?? 0 }}</b></span
            >
            <span class="tool-call__chevron">⌄</span>
          </summary>
          <div class="tool-call__body">
            <div v-if="item.diff" class="tool-call__diff" aria-label="代码差异">
              <code
                v-for="(line, index) in item.diff.split('\n')"
                :key="index"
                :class="{
                  'is-add': line.startsWith('+'),
                  'is-del': line.startsWith('-'),
                  'is-meta': line.startsWith('…'),
                }"
                >{{ line }}</code
              >
            </div>
            <div v-if="item.path">
              <span>文件</span><code>{{ item.path }}</code>
            </div>
            <div>
              <span>状态</span>{{ item.state === 'RUNNING' ? '运行中' : item.state === 'FAILED' ? '失败' : item.state === 'SUCCEEDED' ? '已完成' : '未完成' }}
            </div>
            <div v-if="item.message">
              <span>说明</span>{{ item.message }}
            </div>
            <div v-if="stopped && item.state === 'RUNNING'">
              <span>结果</span>本次生成已停止
            </div>
          </div>
        </details>
      </div>
    </details>
  </div>
</template>

<style scoped>
.generation-result {
  padding: 11px 12px;
  margin-top: 10px;
  background: var(--bg-hover);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
}
.generation-result__head {
  display: flex;
  gap: 9px;
  align-items: flex-start;
}
.generation-result__head > div {
  display: grid;
  flex: 1;
  gap: 2px;
  min-width: 0;
}
.generation-result__head strong {
  color: var(--text-primary);
  font-size: 11px;
  font-weight: 600;
  line-height: 1.4;
}
.generation-result__head small {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.02em;
}
.generation-result__dot {
  flex: none;
  width: 6px;
  height: 6px;
  margin-top: 4px;
  background: var(--forge-green);
  border-radius: 50%;
}
.generation-result__dot--busy {
  background: var(--accent-brand);
  box-shadow: 0 0 0 3px var(--accent-brand-soft);
}
.generation-result__dot--error {
  background: var(--forge-red);
}
.generation-result__live {
  color: var(--accent-brand);
  font-family: var(--font-mono);
  font-size: 8px;
  letter-spacing: 0.1em;
}
.generation-result__details {
  margin-top: 9px;
  border-top: 1px solid var(--border-subtle);
}
.generation-result__details > summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 8px;
  color: var(--text-secondary);
  font-size: 10px;
  cursor: pointer;
  list-style: none;
}
.generation-result__details > summary::-webkit-details-marker {
  display: none;
}
.generation-result__details > summary > span::before {
  display: inline-block;
  margin-right: 5px;
  content: '▸';
  color: var(--text-muted);
  font-family: var(--font-mono);
  transition: transform 0.15s ease;
}
.generation-result__details[open] > summary > span::before {
  transform: rotate(90deg);
}
.generation-result__details > summary > small {
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 9px;
}
.generation-progress {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 360px;
  padding: 8px 0 0;
  overflow: auto;
}
.tool-call {
  background: var(--bg-subtle);
  border: 1px solid transparent;
  border-radius: 10px;
}
.tool-call[open] {
  background: var(--bg-subtle);
  border-color: var(--border-subtle);
}
.tool-call__summary {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 9px;
  color: var(--text-secondary);
  font-size: 11px;
  cursor: pointer;
  list-style: none;
}
.tool-call__summary::-webkit-details-marker {
  display: none;
}
.tool-call__status {
  display: inline-flex;
  flex: 0 0 auto;
  justify-content: center;
  width: 14px;
  color: var(--forge-green);
  font-family: var(--font-mono);
  font-size: 10px;
}
.tool-call__action {
  flex: 0 0 auto;
  color: var(--text-secondary);
  font-weight: 600;
  white-space: nowrap;
}
.tool-call__path {
  min-width: 0;
  overflow: hidden;
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 10px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tool-call__chevron {
  flex: 0 0 auto;
  margin-left: auto;
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1;
  transition: transform 0.15s ease;
}
.tool-call[open] .tool-call__chevron {
  transform: rotate(180deg);
}
.tool-call__body {
  display: grid;
  gap: 4px;
  padding: 0 10px 9px 32px;
  color: var(--text-secondary);
  font-family: var(--font-mono);
  font-size: 10px;
  line-height: 1.55;
}
.tool-call__body > div {
  display: flex;
  gap: 8px;
  align-items: baseline;
  min-width: 0;
  overflow-wrap: anywhere;
}
.tool-call__body > div > span {
  flex: 0 0 auto;
  min-width: 38px;
  color: var(--text-muted);
}
.tool-call__body code {
  font-family: var(--font-mono);
  overflow-wrap: anywhere;
}
.tool-call__stat {
  display: inline-flex;
  flex: none;
  gap: 5px;
  align-items: center;
  margin-left: auto;
  font-family: var(--font-mono);
  font-size: 10px;
}
.tool-call__stat .plus {
  color: var(--status-success);
  font-weight: 600;
}
.tool-call__stat .minus {
  color: var(--status-danger);
  font-weight: 600;
}
.tool-call__diff {
  display: grid;
  max-height: 260px;
  margin: 2px 0 7px;
  overflow: auto;
  font-family: var(--font-mono);
  font-size: 10px;
  line-height: 1.6;
  background: var(--bg-hover);
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
}
.tool-call__diff code {
  display: block;
  min-width: max-content;
  padding: 1px 8px;
  color: var(--text-secondary);
  white-space: pre;
  overflow-wrap: normal;
}
.tool-call__diff code.is-add {
  color: #166534;
  background: rgb(22 163 74 / 10%);
}
.tool-call__diff code.is-del {
  color: #991b1b;
  background: rgb(220 38 38 / 9%);
}
.tool-call__diff code.is-meta {
  color: var(--text-muted);
  font-style: italic;
}
.tool-call--error .tool-call__status,
.tool-call--error .tool-call__action {
  color: var(--forge-red);
}
.tool-call--busy .tool-call__status {
  color: var(--accent-brand);
}
@media (max-width: 620px) {
  .tool-call__path {
    max-width: 120px;
  }
}
</style>
