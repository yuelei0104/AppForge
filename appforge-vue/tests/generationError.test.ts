import { describe, expect, it } from 'vitest'
import { parseGenerationFailure } from '../src/utils/generationError'

describe('generation failure payload', () => {
  it('keeps the structured error fields for the card', () => {
    const failure = parseGenerationFailure({
      taskId: 'task-1',
      category: 'SOURCE',
      code: 'SOURCE_SYNTAX_ERROR',
      stage: 'BUILD',
      message: 'Vue 源码存在语法错误',
      file: 'src/App.vue',
      line: 12,
      column: 3,
      snippet: 'const broken = ;',
      retryable: false,
      suggestion: '请检查语法后重试',
    })
    expect(failure).toEqual({
      taskId: 'task-1',
      category: 'SOURCE',
      code: 'SOURCE_SYNTAX_ERROR',
      stage: 'BUILD',
      message: 'Vue 源码存在语法错误',
      file: 'src/App.vue',
      line: 12,
      column: 3,
      snippet: 'const broken = ;',
      retryable: false,
      suggestion: '请检查语法后重试',
    })
  })

  it('drops invalid positions and rejects incomplete error objects', () => {
    const failure = parseGenerationFailure({
      taskId: 'task-2',
      category: 'MODEL',
      code: 'MODEL_AUTH_FAILED',
      stage: 'MODEL',
      message: '模型 API Key 无效',
      line: -1,
      column: 1.5,
    })
    expect(failure?.line).toBeNull()
    expect(failure?.column).toBeNull()
    expect(failure?.retryable).toBe(false)
    expect(parseGenerationFailure({ category: 'SOURCE', message: 'no task id' })).toBeNull()
    expect(
      parseGenerationFailure({
        taskId: 'task-3',
        category: 'CANCELLED',
        code: 'X',
        stage: 'BUILD',
        message: '不应归类为错误',
      }),
    ).toBeNull()
  })
})
