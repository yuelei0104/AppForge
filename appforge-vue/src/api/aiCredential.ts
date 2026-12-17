import request from '@/request'

interface ApiResponse<T> {
  code: number
  data: T
  message: string
}

export interface AiCredentialStatus {
  byokEnabled: boolean
  platformFallbackEnabled: boolean
  platformKeyConfigured: boolean
  platformFallbackSupported: boolean
  encryptionConfigured: boolean
  configured: boolean
  enabled: boolean
  provider: string
  providerLabel: string
  modelName: string
  apiKeyHint: string
  version: string | number
  updatedTime: string | null
  lastVerifiedTime: string | null
  effectiveSource: 'USER' | 'PLATFORM' | 'NONE' | 'ERROR'
  effectiveSourceLabel: string
  notice: string
}

export interface AiCredentialTestResult {
  ok: boolean
  message: string
}

export interface AiCredentialOverview {
  byokEnabled: boolean
  platformFallbackEnabled: boolean
  encryptionConfigured: boolean
  selectedProvider: string
  providers: AiCredentialStatus[]
}

export interface AiPlatformSettings {
  byokEnabled: boolean
  platformFallbackEnabled: boolean
  platformKeyConfigured: boolean
  encryptionConfigured: boolean
  provider: string
  providerLabel: string
  modelName: string
  providers: {
    provider: string
    providerLabel: string
    modelName: string
    platformKeyConfigured: boolean
  }[]
}

export function getAiCredential() {
  return request<ApiResponse<AiCredentialStatus>>('/ai/credential', { method: 'GET' })
}

export function getAiCredentialOverview() {
  return request<ApiResponse<AiCredentialOverview>>('/ai/credential/providers', {
    method: 'GET',
  })
}

export function saveAiCredential(provider: string, apiKey: string) {
  return request<ApiResponse<AiCredentialStatus>>('/ai/credential', {
    method: 'PUT',
    data: { provider, apiKey },
  })
}

export function setAiCredentialEnabled(provider: string, enabled: boolean) {
  return request<ApiResponse<AiCredentialStatus>>('/ai/credential/enabled', {
    method: 'POST',
    data: { provider, enabled },
  })
}

export function deleteAiCredential(provider: string) {
  return request<ApiResponse<AiCredentialStatus>>(
    `/ai/credential?provider=${encodeURIComponent(provider)}`,
    { method: 'DELETE' },
  )
}

export function testAiCredential(provider: string, apiKey?: string) {
  return request<ApiResponse<AiCredentialTestResult>>('/ai/credential/test', {
    method: 'POST',
    data: apiKey ? { provider, apiKey } : { provider },
  })
}

export function selectAiProvider(provider: string) {
  return request<ApiResponse<AiCredentialOverview>>('/ai/credential/selected', {
    method: 'POST',
    data: { provider },
  })
}

export function getAiAdminSettings() {
  return request<ApiResponse<AiPlatformSettings>>('/ai/credential/admin/settings', {
    method: 'GET',
  })
}

export function setAiPlatformFallback(enabled: boolean) {
  return request<ApiResponse<AiPlatformSettings>>('/ai/credential/admin/platform-fallback', {
    method: 'POST',
    data: { enabled },
  })
}
