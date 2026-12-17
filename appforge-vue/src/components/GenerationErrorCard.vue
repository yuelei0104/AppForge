<script setup lang="ts">
import { computed } from 'vue'
import type { GenerationFailureDetail } from '@/api/workspace'
import { generationErrorCategoryLabels } from '@/utils/generationError'

const props = defineProps<{ error: GenerationFailureDetail }>()

const location = computed(() => {
  if (!props.error.file) return ''
  const line = props.error.line ? `:${props.error.line}` : ''
  const column = props.error.line && props.error.column ? `:${props.error.column}` : ''
  return `${props.error.file}${line}${column}`
})

const locationHint = computed(() => {
  if (!props.error.file)
    return props.error.category === 'MODEL' || props.error.category === 'ENVIRONMENT'
      ? '该错误发生在模型或构建环境层，没有可对应的本次源码位置。'
      : '日志中没有可校验的源码路径，因此不展示源码片段。'
  if (!props.error.line) return '日志只定位到文件，没有可校验的行号，因此不展示代码片段。'
  if (!props.error.snippet) return '日志定位到的行不在本次失败工作区的有效范围内，因此不展示代码片段。'
  return ''
})

const categoryClass = computed(() => `generation-error-card--${props.error.category.toLowerCase()}`)
</script>

<template>
  <section
    class="generation-error-card"
    :class="categoryClass"
    role="alert"
    aria-live="assertive"
  >
    <header class="generation-error-card__head">
      <span class="generation-error-card__category">
        {{ generationErrorCategoryLabels[error.category] || '暂未识别的构建错误' }}
      </span>
      <code class="generation-error-card__code">{{ error.code }}</code>
      <span v-if="error.retryable" class="generation-error-card__retryable">可重试</span>
    </header>

    <h3 class="generation-error-card__message">{{ error.message }}</h3>

    <div v-if="location" class="generation-error-card__location">
      <span>源码位置</span>
      <code>{{ location }}</code>
    </div>

    <div v-if="error.snippet" class="generation-error-card__snippet">
      <div class="generation-error-card__label">本次失败工作区 · 代码片段</div>
      <pre><code>{{ error.snippet }}</code></pre>
    </div>

    <p v-if="locationHint" class="generation-error-card__hint">{{ locationHint }}</p>

    <p v-if="error.suggestion" class="generation-error-card__suggestion">
      <strong>处理建议</strong>{{ error.suggestion }}
    </p>

    <footer class="generation-error-card__footer">
      <span>任务编号</span>
      <code>{{ error.taskId }}</code>
    </footer>
  </section>
</template>

<style scoped>
.generation-error-card {
  --error-accent: var(--forge-red);
  --error-border: #e8b8ad;
  --error-surface: #fff7f4;
  flex: none;
  padding: 14px 16px;
  color: var(--forge-ink);
  background: var(--error-surface);
  border: 1px solid var(--error-border);
  border-radius: var(--forge-radius-md);
  box-shadow: var(--forge-shadow-sm);
}

.generation-error-card--dependency {
  --error-accent: #8a5a12;
  --error-border: #e4c896;
  --error-surface: #fffaf0;
}

.generation-error-card--model {
  --error-accent: #5c46a6;
  --error-border: #cbbfec;
  --error-surface: #fbf8ff;
}

.generation-error-card--environment {
  --error-accent: #2f5e8a;
  --error-border: #b7d1e8;
  --error-surface: #f5faff;
}

.generation-error-card--unknown {
  --error-accent: var(--forge-muted);
  --error-border: var(--forge-line);
  --error-surface: var(--forge-card);
}

.generation-error-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.generation-error-card__category {
  padding: 2px 8px;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  background: var(--error-accent);
  border-radius: 999px;
}

.generation-error-card__code {
  color: var(--error-accent);
  font-family: var(--forge-font-mono);
  font-size: 11px;
  overflow-wrap: anywhere;
}

.generation-error-card__retryable {
  margin-left: auto;
  color: var(--error-accent);
  font-size: 12px;
  font-weight: 600;
}

.generation-error-card__message {
  margin: 0 0 8px;
  font-size: 15px;
  line-height: 1.55;
}

.generation-error-card__location {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  margin: 8px 0;
  font-size: 12px;
  color: var(--forge-muted);
}

.generation-error-card__location code,
.generation-error-card__footer code {
  font-family: var(--forge-font-mono);
  color: var(--forge-ink);
  overflow-wrap: anywhere;
}

.generation-error-card__snippet {
  margin-top: 8px;
}

.generation-error-card__label {
  margin-bottom: 4px;
  color: var(--forge-muted);
  font-size: 11px;
}

.generation-error-card pre {
  margin: 0;
  padding: 9px 10px;
  overflow: auto;
  max-height: 180px;
  color: #f5f1ea;
  background: #201e23;
  border-radius: 8px;
  font-family: var(--forge-font-mono);
  font-size: 12px;
  line-height: 1.6;
}

.generation-error-card__hint {
  margin: 8px 0 0;
  color: var(--forge-muted);
  font-size: 12px;
  line-height: 1.6;
}

.generation-error-card__suggestion {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.65;
}

.generation-error-card__suggestion strong {
  display: inline-block;
  margin-right: 8px;
  color: var(--error-accent);
}

.generation-error-card__footer {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: baseline;
  margin-top: 10px;
  padding-top: 8px;
  color: var(--forge-muted);
  font-size: 11px;
  border-top: 1px dashed var(--error-border);
}
</style>
