import type { GenerationErrorCategory, GenerationFailureDetail } from '@/api/workspace'

export const generationErrorCategoryLabels: Record<GenerationErrorCategory, string> = {
  SOURCE: '源码错误',
  DEPENDENCY: '依赖错误',
  MODEL: '模型错误',
  ENVIRONMENT: '环境错误',
  UNKNOWN: '暂未识别的构建错误',
}

const categories = new Set<GenerationErrorCategory>([
  'SOURCE',
  'DEPENDENCY',
  'MODEL',
  'ENVIRONMENT',
  'UNKNOWN',
])

function text(value: unknown, max = 1024) {
  return typeof value === 'string' ? value.slice(0, max) : null
}

function position(value: unknown) {
  return typeof value === 'number' && Number.isInteger(value) && value > 0 ? value : null
}

/** SSE 的 error 字段和接口返回共用校验，避免把不完整数据渲染成错误卡片。 */
export function parseGenerationFailure(value: unknown): GenerationFailureDetail | null {
  if (!value || typeof value !== 'object') return null
  const raw = value as Record<string, unknown>
  const taskId = text(raw.taskId, 64)
  const category = typeof raw.category === 'string' ? raw.category : ''
  const code = text(raw.code, 64)
  const stage = text(raw.stage, 32)
  const message = text(raw.message, 1024)
  if (!taskId || !categories.has(category as GenerationErrorCategory) || !code || !stage || !message)
    return null
  return {
    taskId,
    category: category as GenerationErrorCategory,
    code,
    stage,
    message,
    file: text(raw.file, 512),
    line: position(raw.line),
    column: position(raw.column),
    snippet: text(raw.snippet, 2000),
    retryable: raw.retryable === true,
    suggestion: text(raw.suggestion, 1024),
  }
}
