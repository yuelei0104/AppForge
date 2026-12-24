<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { CheckOutlined, DownOutlined, KeyOutlined } from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import {
  deleteAiCredential,
  getAiCredentialOverview,
  saveAiCredential,
  selectAiProvider,
  setAiCredentialEnabled,
  testAiCredential,
  type AiCredentialOverview,
  type AiCredentialStatus,
} from '@/api/aiCredential'

const overview = ref<AiCredentialOverview | null>(null)
const loading = ref(false)
const error = ref('')
const apiKeys = reactive<Record<string, string>>({})
const busy = reactive<Record<string, string>>({})
const formErrors = reactive<Record<string, string>>({})
const activeProvider = ref('')

const providers = computed(() => overview.value?.providers ?? [])
const selectedStatus = computed(() =>
  providers.value.find((item) => item.provider === overview.value?.selectedProvider),
)
const activeStatus = computed(() =>
  providers.value.find((item) => item.provider === activeProvider.value),
)

function ensureState(provider: string) {
  if (!(provider in apiKeys)) apiKeys[provider] = ''
  if (!(provider in busy)) busy[provider] = ''
  if (!(provider in formErrors)) formErrors[provider] = ''
}

function isSelected(provider: string) {
  return overview.value?.selectedProvider === provider
}

function ensureActiveProvider() {
  if (activeStatus.value) return
  activeProvider.value = selectedStatus.value?.provider || providers.value[0]?.provider || ''
}

function providerMark(provider: AiCredentialStatus) {
  return (provider.providerLabel || provider.provider || '?').trim().slice(0, 1).toUpperCase()
}

function sourceTone(provider: AiCredentialStatus) {
  if (provider.effectiveSource === 'USER') return 'user'
  if (provider.effectiveSource === 'PLATFORM') return 'platform'
  if (provider.effectiveSource === 'ERROR') return 'error'
  return 'none'
}

function canSelect(provider: AiCredentialStatus) {
  if (isSelected(provider.provider)) return false
  return provider.effectiveSource === 'USER' || provider.effectiveSource === 'PLATFORM'
}

function inputDisabled(provider: AiCredentialStatus) {
  return !provider.byokEnabled || busy[provider.provider] !== ''
}

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    const response = await getAiCredentialOverview()
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || '读取模型 Key 状态失败')
    }
    overview.value = response.data.data
    response.data.data.providers.forEach((item) => ensureState(item.provider))
    ensureActiveProvider()
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '读取模型 Key 状态失败，请稍后重试'
  } finally {
    if (showLoading) loading.value = false
  }
}

async function save(provider: AiCredentialStatus) {
  const value = apiKeys[provider.provider]?.trim() || ''
  if (!value) {
    formErrors[provider.provider] = `请输入 ${provider.providerLabel} API Key`
    return
  }
  busy[provider.provider] = 'save'
  formErrors[provider.provider] = ''
  try {
    const response = await saveAiCredential(provider.provider, value)
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || `保存 ${provider.providerLabel} API Key 失败`)
    }
    apiKeys[provider.provider] = ''
    message.success(`${provider.providerLabel} API Key 已保存并启用`)
    await load(false)
  } catch (failure) {
    formErrors[provider.provider] =
      failure instanceof Error ? failure.message : `保存 ${provider.providerLabel} API Key 失败`
  } finally {
    busy[provider.provider] = ''
  }
}

async function test(provider: AiCredentialStatus) {
  const value = apiKeys[provider.provider]?.trim() || ''
  if (!value && !provider.configured) {
    formErrors[provider.provider] = `请先填写 ${provider.providerLabel} API Key`
    return
  }
  busy[provider.provider] = 'test'
  formErrors[provider.provider] = ''
  try {
    const response = await testAiCredential(provider.provider, value || undefined)
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || `测试 ${provider.providerLabel} 连接失败`)
    }
    if (response.data.data.ok) {
      message.success(
        response.data.data.message
          ? `${provider.providerLabel}：${response.data.data.message}`
          : `${provider.providerLabel} 连接成功`,
      )
      if (!value) await load(false)
    } else {
      formErrors[provider.provider] =
        response.data.data.message || `${provider.providerLabel} 连接失败`
    }
  } catch (failure) {
    formErrors[provider.provider] =
      failure instanceof Error ? failure.message : `测试 ${provider.providerLabel} 连接失败`
  } finally {
    busy[provider.provider] = ''
  }
}

async function toggle(provider: AiCredentialStatus, checked: unknown) {
  const enabled = Boolean(checked)
  if (!provider.configured) return
  busy[provider.provider] = 'toggle'
  formErrors[provider.provider] = ''
  try {
    const response = await setAiCredentialEnabled(provider.provider, enabled)
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || '更新模型 Key 状态失败')
    }
    message.success(
      enabled
        ? `${provider.providerLabel} API Key 已启用`
        : `${provider.providerLabel} API Key 已停用`,
    )
    await load(false)
    if (enabled) {
      const refreshed = providers.value.find((item) => item.provider === provider.provider)
      if (refreshed && !isSelected(refreshed.provider) && canSelect(refreshed))
        await select(refreshed)
    }
  } catch (failure) {
    formErrors[provider.provider] =
      failure instanceof Error ? failure.message : '更新模型 Key 状态失败'
    await load(false)
  } finally {
    busy[provider.provider] = ''
  }
}

async function select(provider: AiCredentialStatus) {
  if (!canSelect(provider)) return
  busy[provider.provider] = 'select'
  formErrors[provider.provider] = ''
  try {
    const response = await selectAiProvider(provider.provider)
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || '切换 Provider 失败')
    }
    overview.value = response.data.data
    response.data.data.providers.forEach((item) => ensureState(item.provider))
    activeProvider.value = provider.provider
    message.success(`之后的生成任务将使用 ${provider.providerLabel}`)
  } catch (failure) {
    formErrors[provider.provider] =
      failure instanceof Error ? failure.message : '切换 Provider 失败'
  } finally {
    busy[provider.provider] = ''
  }
}

function chooseProvider(providerKey: string) {
  activeProvider.value = providerKey
  const status = providers.value.find((item) => item.provider === providerKey)
  if (status && canSelect(status)) void select(status)
}

function onMenuClick(info: { key: string }) {
  chooseProvider(info.key)
}

function remove(provider: AiCredentialStatus) {
  Modal.confirm({
    title: `删除 ${provider.providerLabel} API Key`,
    content:
      '删除只移除 AppForge 中保存的配置，不代表撤销供应商侧的 Key，也不会取消正在运行的任务；运行中的任务会继续使用启动时的凭据快照。',
    okText: '删除',
    cancelText: '取消',
    async onOk() {
      busy[provider.provider] = 'delete'
      formErrors[provider.provider] = ''
      try {
        const response = await deleteAiCredential(provider.provider)
        if (response.data.code !== 0 || !response.data.data) {
          throw new Error(response.data.message || '删除模型 API Key 失败')
        }
        apiKeys[provider.provider] = ''
        message.success(`${provider.providerLabel} API Key 已删除`)
        await load(false)
      } catch (failure) {
        formErrors[provider.provider] =
          failure instanceof Error ? failure.message : '删除模型 API Key 失败'
      } finally {
        busy[provider.provider] = ''
      }
    },
  })
}

onMounted(() => load())
</script>

<template>
  <section class="settings-card ai-settings-card" aria-labelledby="ai-credential-title">
    <div class="card-heading">
      <KeyOutlined />
      <h2 id="ai-credential-title">模型 API Key</h2>
    </div>
    <p class="card-description">
      每个 Provider 独立保存 API Key；只保存不会自动切换当前 Provider。运行中的任务继续使用启动时的快照。
    </p>
    <a-alert v-if="error" :message="error" type="error" show-icon role="alert" class="ai-notice" />
    <a-alert
      v-if="overview && !overview.byokEnabled"
      message="管理员已关闭 BYOK，当前无法使用个人 API Key。"
      type="warning"
      show-icon
      class="ai-notice"
    />
    <a-spin :spinning="loading">
      <div v-if="providers.length" class="ai-provider-picker">
        <div class="ai-picker-label">模型 Provider</div>
        <a-dropdown
          :trigger="['click']"
          placement="bottomLeft"
          overlay-class-name="ai-provider-menu"
        >
          <button
            type="button"
            class="ai-picker"
            :aria-label="`选择模型 Provider，当前为 ${activeStatus?.providerLabel || ''}`"
          >
            <span class="provider-mark">{{ activeStatus ? providerMark(activeStatus) : '?' }}</span>
            <span class="ai-picker-copy">
              <strong>{{ activeStatus?.providerLabel || '选择 Provider' }}</strong>
              <small>{{ activeStatus?.modelName || '选择一个 Provider 管理 Key' }}</small>
            </span>
            <span
              v-if="activeStatus"
              class="ai-source-badge"
              :class="`ai-source-badge--${sourceTone(activeStatus)}`"
            >
              {{ activeStatus.effectiveSourceLabel }}
            </span>
            <DownOutlined class="ai-picker-arrow" />
          </button>
          <template #overlay>
            <a-menu
              class="ai-provider-menu-list"
              :selected-keys="[activeProvider]"
              @click="onMenuClick"
            >
              <a-menu-item v-for="provider in providers" :key="provider.provider">
                <div class="ai-menu-item">
                  <span class="provider-mark provider-mark--small">{{
                    providerMark(provider)
                  }}</span>
                  <span class="ai-menu-copy">
                    <span class="ai-menu-title">{{ provider.providerLabel }}</span>
                    <span class="ai-menu-meta">
                      {{ provider.modelName }} · {{ provider.effectiveSourceLabel }}
                    </span>
                  </span>
                  <span
                    class="ai-source-badge"
                    :class="`ai-source-badge--${sourceTone(provider)}`"
                  >
                    {{ provider.effectiveSourceLabel }}
                  </span>
                  <CheckOutlined
                    v-if="activeProvider === provider.provider"
                    class="ai-menu-check"
                  />
                </div>
              </a-menu-item>
            </a-menu>
          </template>
        </a-dropdown>
      </div>
      <div
        v-if="activeStatus"
        :key="activeStatus.provider"
        class="ai-provider"
        :class="{ 'ai-provider--selected': isSelected(activeStatus.provider) }"
        :aria-label="`${activeStatus.providerLabel} 模型 Key`"
      >
        <div class="ai-provider__head">
          <div class="ai-provider__identity">
            <span class="provider-mark">{{ providerMark(activeStatus) }}</span>
            <div>
              <div class="ai-provider__title">
                <strong>{{ activeStatus.providerLabel }}</strong>
              </div>
              <p class="ai-provider__meta">
                {{ activeStatus.modelName }} · Provider：{{ activeStatus.provider }}
              </p>
            </div>
          </div>
          <label class="ai-switch">
            <a-switch
              :checked="activeStatus.enabled"
              :loading="busy[activeStatus.provider] === 'toggle'"
              :disabled="
                !activeStatus.byokEnabled ||
                !activeStatus.configured ||
                busy[activeStatus.provider] !== ''
              "
              :aria-label="`启用我的 ${activeStatus.providerLabel} API Key`"
              @change="toggle(activeStatus, $event)"
            />
            <span>启用我的 Key</span>
          </label>
        </div>
        <div class="ai-credential-row">
          <div class="ai-credential-main">
            <template v-if="activeStatus.configured">
              <i
                class="ai-credential-dot"
                :class="{ 'is-idle': !activeStatus.enabled }"
              />
              <code>{{ activeStatus.apiKeyHint }}</code>
              <span>{{ activeStatus.enabled ? '已配置' : '已停用' }}</span>
            </template>
            <template v-else>
              <i class="ai-credential-dot is-idle" />
              <span>未配置个人 Key</span>
            </template>
          </div>
          <div class="ai-credential-fallback">
            <template v-if="activeStatus.platformFallbackSupported">
              平台兜底{{ activeStatus.platformFallbackEnabled ? '已开启' : '已关闭' }}
              <template v-if="!activeStatus.platformKeyConfigured"> · 平台 Key 未配置</template>
            </template>
            <template v-else>仅使用个人 Key</template>
          </div>
        </div>
        <a-alert
          v-if="activeStatus.notice"
          :message="activeStatus.notice"
          :type="activeStatus.effectiveSource === 'ERROR' ? 'warning' : 'info'"
          show-icon
          class="ai-notice ai-notice--compact"
        />
        <a-alert
          v-if="formErrors[activeStatus.provider]"
          :message="formErrors[activeStatus.provider]"
          type="error"
          show-icon
          role="alert"
          class="ai-notice ai-notice--compact"
        />
        <a-form layout="vertical" @submit.prevent>
          <a-form-item
            :label="`新的 ${activeStatus.providerLabel} API Key`"
            extra="只填写 API Key，不要填写模型名或接口地址。保存后的查询接口只返回掩码；填写阶段可主动显示输入内容。"
          >
            <a-input-password
              v-model:value="apiKeys[activeStatus.provider]"
              autocomplete="off"
              :placeholder="`请输入 ${activeStatus.providerLabel} API Key`"
              :aria-label="`${activeStatus.providerLabel} API Key`"
              :disabled="inputDisabled(activeStatus)"
              :maxlength="512"
            />
          </a-form-item>
        </a-form>
        <div class="ai-actions">
          <div class="ai-actions__primary">
            <a-button
              type="primary"
              :loading="busy[activeStatus.provider] === 'save'"
              :disabled="
                busy[activeStatus.provider] !== '' ||
                !activeStatus.byokEnabled ||
                !(apiKeys[activeStatus.provider] || '').trim()
              "
              @click="save(activeStatus)"
            >
              保存 Key
            </a-button>
            <a-button
              :loading="busy[activeStatus.provider] === 'test'"
              :disabled="
                busy[activeStatus.provider] !== '' ||
                (!(apiKeys[activeStatus.provider] || '').trim() && !activeStatus.configured)
              "
              @click="test(activeStatus)"
            >
              测试连接
            </a-button>
          </div>
          <a-button
            v-if="activeStatus.configured"
            type="text"
            class="ai-delete-link"
            :loading="busy[activeStatus.provider] === 'delete'"
            :disabled="busy[activeStatus.provider] !== ''"
            @click="remove(activeStatus)"
          >
            删除 Key
          </a-button>
        </div>
      </div>
    </a-spin>
    <details class="ai-help">
      <summary>使用说明</summary>
      <p>
        测试连接只发送一次最小模型请求，可能消耗少量模型额度；它不能证明流式输出、工具调用和 Vue
        工程生成一定兼容，这些能力仍由生成链路回归验证。
      </p>
      <p>
        使用自己的 Key 时，鉴权失败、余额不足或限流会直接提示，不会自动切换到其它 Provider 或平台
        Key。平台兜底按 Provider 使用各自配置的平台 Key。
      </p>
    </details>
  </section>
</template>

<style scoped>
.ai-settings-card {
  grid-column: 1 / -1;
}
.ai-settings-card .card-heading {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--forge-accent, var(--accent-brand));
}
.ai-settings-card .card-heading > :deep(.anticon) {
  display: inline-grid;
  width: 30px;
  height: 30px;
  place-items: center;
  font-size: 15px;
  background: var(--accent-brand-soft);
  border-radius: 9px;
}
.ai-settings-card h2 {
  margin: 0;
  color: var(--text-primary);
  font-size: 20px;
}
.ai-current {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 12px 14px;
  margin: 0 0 14px;
  color: var(--text-secondary);
  font-size: 13px;
  background: #faf8f5;
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
}
.ai-current strong {
  color: var(--text-primary);
}
.ai-provider {
  padding: 18px;
  margin-bottom: 14px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-radius: 14px;
}
.ai-provider--selected {
  border-color: var(--border-strong);
  box-shadow: 0 0 0 2px rgb(102 84 217 / 8%);
}
.ai-provider__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.ai-provider__title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.ai-provider__title strong {
  color: var(--text-primary);
  font-size: 16px;
}
.ai-provider__meta {
  margin: 6px 0 0;
  color: var(--text-secondary);
  font-size: 12px;
}
.ai-provider__status {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 24px;
  padding: 12px 0;
  color: var(--text-secondary);
  font-size: 13px;
}
.ai-provider__status code {
  margin-right: 6px;
  font-size: 12px;
}
.ai-notice {
  margin-top: 12px;
  margin-bottom: 12px;
}
.ai-notice--compact {
  margin: 0 0 12px;
}
.ai-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}
.ai-enable-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
  color: var(--forge-muted, var(--text-secondary));
  font-size: 13px;
}
@media (max-width: 620px) {
  .ai-provider {
    padding: 14px;
  }
  .ai-provider__head {
    flex-direction: column;
  }
}

/* Compact provider picker: one visible configuration panel, other providers in a list. */
.ai-settings-card {
  background: linear-gradient(180deg, var(--bg-surface) 0%, var(--bg-surface) 100%);
}
.ai-settings-card .card-description {
  max-width: 680px;
  margin-bottom: 18px;
  font-size: 13px;
}
.ai-current {
  width: fit-content;
  max-width: 100%;
  padding: 8px 12px;
  margin-bottom: 16px;
  background: var(--bg-hover);
  border-color: #e7edff;
  border-radius: 999px;
  font-size: 12px;
}
.ai-provider-picker {
  margin-bottom: 14px;
}
.ai-picker-label {
  margin: 0 0 7px 2px;
  color: var(--text-muted);
  font-size: 11px;
  letter-spacing: 0.08em;
}
.ai-picker {
  display: flex;
  width: 100%;
  min-width: 0;
  align-items: center;
  gap: 11px;
  padding: 10px 12px;
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  border-radius: 16px;
  box-shadow: var(--shadow-card);
  transition:
    border-color 0.18s ease,
    box-shadow 0.18s ease;
}
.ai-picker:hover {
  border-color: var(--border-strong);
  box-shadow: 0 8px 24px rgb(24 24 27 / 8%);
}
.ai-picker:focus-visible {
  outline: 2px solid var(--accent-brand);
  outline-offset: 2px;
}
.provider-mark {
  display: inline-grid;
  flex: 0 0 auto;
  width: 36px;
  height: 36px;
  place-items: center;
  color: var(--accent-brand);
  font-size: 15px;
  font-weight: 700;
  background: linear-gradient(135deg, var(--accent-brand-soft) 0%, var(--bg-hover) 100%);
  border-radius: 11px;
}
.provider-mark--small {
  width: 30px;
  height: 30px;
  font-size: 13px;
  border-radius: 9px;
}
.ai-picker-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}
.ai-picker-copy strong {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 650;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-picker-copy small {
  overflow: hidden;
  color: var(--text-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-picker-arrow {
  flex: 0 0 auto;
  color: var(--text-muted);
  font-size: 11px;
}
.ai-source-badge {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  padding: 3px 8px;
  color: #777486;
  font-size: 11px;
  line-height: 1.4;
  background: #f3f2f7;
  border-radius: 999px;
  white-space: nowrap;
}
.ai-source-badge--user {
  color: #15803d;
  background: transparent;
}
.ai-source-badge--platform {
  color: var(--text-secondary);
  background: transparent;
}
.ai-source-badge--error {
  color: #b45309;
  background: transparent;
}
.ai-provider {
  padding: 18px;
  margin-bottom: 0;
  background: var(--bg-surface);
  border-color: var(--border-subtle);
  border-radius: 18px;
  box-shadow: var(--shadow-card);
}
.ai-provider--selected {
  border-color: rgb(217 93 57 / 35%);
  box-shadow: 0 0 0 2px rgb(102 84 217 / 6%), var(--shadow-card);
}
.ai-provider__identity {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  gap: 11px;
}
.ai-provider__head {
  align-items: center;
}
.ai-provider__title strong {
  font-size: 15px;
}
.ai-provider__meta {
  margin-top: 4px;
  font-size: 11px;
}
.ai-provider__status {
  gap: 7px 22px;
  padding: 11px 12px;
  margin: 0 0 13px;
  background: var(--bg-hover);
  border: 1px solid var(--border-subtle);
  border-radius: 11px;
  font-size: 12px;
}
.ai-provider :deep(.ant-form-item) {
  margin-bottom: 14px;
}
.ai-provider :deep(.ant-form-item-extra) {
  font-size: 12px;
  line-height: 1.65;
}
.ai-help {
  margin-top: 16px;
  padding: 11px 13px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.75;
  background: var(--bg-hover);
  border: 1px solid var(--border-subtle);
  border-radius: 11px;
}
.ai-help summary {
  cursor: pointer;
  color: var(--text-secondary);
  font-weight: 550;
}
.ai-help p {
  margin: 8px 0 0;
}
:global(.ai-provider-menu .ant-dropdown-menu) {
  min-width: 330px;
  padding: 7px;
  background: var(--bg-surface);
  border-radius: 16px;
  box-shadow: 0 16px 40px rgb(24 24 27 / 12%);
}
:global(.ai-provider-menu .ant-dropdown-menu-item) {
  padding: 7px 8px;
  border-radius: 11px;
}
:global(.ai-provider-menu .ant-dropdown-menu-item-selected) {
  background: var(--accent-brand-soft);
}
.ai-menu-item {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
  padding: 3px 0;
}
.ai-menu-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}
.ai-menu-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
}
.ai-menu-meta {
  overflow: hidden;
  color: var(--text-muted);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-menu-current {
  padding: 1px 6px;
  color: var(--accent-brand);
  font-size: 10px;
  font-weight: 500;
  background: var(--accent-brand-soft);
  border-radius: 999px;
}
.ai-menu-check {
  flex: 0 0 auto;
  color: var(--accent-brand);
  font-size: 12px;
}
@media (max-width: 620px) {
  .ai-picker {
    gap: 8px;
  }
  .ai-source-badge {
    display: none;
  }
  :global(.ai-provider-menu .ant-dropdown-menu) {
    min-width: 280px;
  }
}
.ai-provider__head {
  align-items: flex-start;
}
.ai-switch {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 7px;
  color: var(--text-secondary);
  font-size: 12px;
  white-space: nowrap;
}
.ai-credential-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  align-items: center;
  justify-content: space-between;
  padding: 11px 12px;
  margin: 0 0 14px;
  color: var(--text-secondary);
  font-size: 12px;
  background: #faf8f5;
  border: 1px solid var(--border-subtle);
  border-radius: 11px;
}
.ai-credential-main {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}
.ai-credential-main code {
  color: var(--text-secondary);
  font-family: var(--font-mono);
  font-size: 11px;
}
.ai-credential-dot {
  flex: none;
  width: 6px;
  height: 6px;
  background: var(--status-success);
  border-radius: 50%;
}
.ai-credential-dot.is-idle {
  background: var(--text-muted);
}
.ai-credential-fallback {
  color: var(--text-muted);
  font-size: 11px;
}
.ai-provider :deep(.ant-form-item) {
  max-width: 480px;
  margin-bottom: 14px;
}
.ai-provider :deep(.ant-form-item-extra) {
  color: var(--text-muted);
  font-size: 11px;
  line-height: 1.65;
}
.ai-actions {
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 0;
}
.ai-actions__primary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}
.ai-delete-link {
  padding: 0 2px;
  color: var(--text-secondary);
}
.ai-delete-link:hover {
  color: var(--status-danger) !important;
}
@media (max-width: 620px) {
  .ai-provider__head {
    flex-direction: column;
  }
  .ai-switch {
    padding-top: 2px;
  }
  .ai-actions {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
