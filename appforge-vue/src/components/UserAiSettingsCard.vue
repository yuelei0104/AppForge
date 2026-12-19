<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { KeyOutlined } from '@ant-design/icons-vue'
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

const providers = computed(() => overview.value?.providers ?? [])
const selectedStatus = computed(() =>
  providers.value.find((item) => item.provider === overview.value?.selectedProvider),
)

function ensureState(provider: string) {
  if (!(provider in apiKeys)) apiKeys[provider] = ''
  if (!(provider in busy)) busy[provider] = ''
  if (!(provider in formErrors)) formErrors[provider] = ''
}

function isSelected(provider: string) {
  return overview.value?.selectedProvider === provider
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
    message.success(`之后的生成任务将使用 ${provider.providerLabel}`)
  } catch (failure) {
    formErrors[provider.provider] =
      failure instanceof Error ? failure.message : '切换 Provider 失败'
  } finally {
    busy[provider.provider] = ''
  }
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
      支持 DeepSeek、千问、OpenAI 三家 API Key。你可以同时保存多家 Key，并通过“设为当前”
      选择下一次生成任务使用的 Provider；只保存 Key 不会自动切换当前 Provider。运行中的任务继续使用启动时的快照。
    </p>
    <div v-if="selectedStatus" class="ai-current">
      <span>下一次生成使用</span>
      <strong>{{ selectedStatus.providerLabel }}</strong>
      <span>·</span>
      <span>{{ selectedStatus.effectiveSourceLabel }}</span>
    </div>
    <a-alert v-if="error" :message="error" type="error" show-icon role="alert" class="ai-notice" />
    <a-alert
      v-if="overview && !overview.byokEnabled"
      message="管理员已关闭 BYOK，当前无法使用个人 API Key。"
      type="warning"
      show-icon
      class="ai-notice"
    />
    <a-spin :spinning="loading">
      <div
        v-for="provider in providers"
        :key="provider.provider"
        class="ai-provider"
        :class="{ 'ai-provider--selected': isSelected(provider.provider) }"
        :aria-label="`${provider.providerLabel} 模型 Key`"
      >
        <div class="ai-provider__head">
          <div>
            <div class="ai-provider__title">
              <strong>{{ provider.providerLabel }}</strong>
              <a-tag v-if="isSelected(provider.provider)" color="purple">下次生成使用</a-tag>
              <a-tag
                :color="
                  provider.effectiveSource === 'USER'
                    ? 'green'
                    : provider.effectiveSource === 'PLATFORM'
                      ? 'blue'
                      : 'default'
                "
              >
                {{ provider.effectiveSourceLabel }}
              </a-tag>
            </div>
            <p class="ai-provider__meta">
              模型：{{ provider.modelName }} · Provider：{{ provider.provider }}
            </p>
          </div>
          <a-button
            v-if="!isSelected(provider.provider)"
            size="small"
            :loading="busy[provider.provider] === 'select'"
            :disabled="!canSelect(provider) || busy[provider.provider] !== ''"
            @click="select(provider)"
          >
            设为当前
          </a-button>
        </div>
        <div class="ai-provider__status">
          <span>
            我的 Key：
            <strong v-if="provider.configured">
              <code>{{ provider.apiKeyHint }}</code>
              <a-tag :color="provider.enabled ? 'green' : 'default'">
                {{ provider.enabled ? '已启用' : '已停用' }}
              </a-tag>
            </strong>
            <strong v-else>未保存</strong>
          </span>
          <span v-if="provider.platformFallbackSupported">
            平台 Key 兜底：{{ provider.platformFallbackEnabled ? '管理员已开启' : '管理员已关闭' }}
            <template v-if="!provider.platformKeyConfigured">（平台 Key 未配置）</template>
          </span>
          <span v-else>平台兜底：不适用（此 Provider 需使用个人 Key）</span>
        </div>
        <a-alert
          v-if="provider.notice"
          :message="provider.notice"
          :type="provider.effectiveSource === 'ERROR' ? 'warning' : 'info'"
          show-icon
          class="ai-notice ai-notice--compact"
        />
        <a-alert
          v-if="formErrors[provider.provider]"
          :message="formErrors[provider.provider]"
          type="error"
          show-icon
          role="alert"
          class="ai-notice ai-notice--compact"
        />
        <a-form layout="vertical" @submit.prevent>
          <a-form-item
            :label="`新的 ${provider.providerLabel} API Key`"
            extra="只填写 API Key，不要填写模型名或接口地址。保存后的查询接口只返回掩码；填写阶段可主动显示输入内容。"
          >
            <a-input-password
              v-model:value="apiKeys[provider.provider]"
              autocomplete="off"
              :placeholder="`请输入 ${provider.providerLabel} API Key`"
              :aria-label="`${provider.providerLabel} API Key`"
              :disabled="inputDisabled(provider)"
              :maxlength="512"
            />
          </a-form-item>
        </a-form>
        <div class="ai-actions">
          <a-button
            :loading="busy[provider.provider] === 'test'"
            :disabled="
              busy[provider.provider] !== '' ||
              (!(apiKeys[provider.provider] || '').trim() && !provider.configured)
            "
            @click="test(provider)"
          >
            测试连接
          </a-button>
          <a-button
            type="primary"
            :loading="busy[provider.provider] === 'save'"
            :disabled="
              busy[provider.provider] !== '' ||
              !provider.byokEnabled ||
              !(apiKeys[provider.provider] || '').trim()
            "
            @click="save(provider)"
          >
            保存并启用 Key
          </a-button>
          <a-button
            v-if="provider.configured"
            danger
            :loading="busy[provider.provider] === 'delete'"
            :disabled="busy[provider.provider] !== ''"
            @click="remove(provider)"
          >
            删除我的 Key
          </a-button>
        </div>
        <div v-if="provider.configured" class="ai-enable-row">
          <a-switch
            :checked="provider.enabled"
            :loading="busy[provider.provider] === 'toggle'"
            :disabled="!provider.byokEnabled || busy[provider.provider] !== ''"
            :aria-label="`启用我的 ${provider.providerLabel} API Key`"
            @change="toggle(provider, $event)"
          />
          <span>启用我的 {{ provider.providerLabel }} API Key</span>
        </div>
      </div>
    </a-spin>
    <a-alert
      message="测试连接只发送一次最小模型请求，可能消耗少量模型额度；它不能证明流式输出、工具调用和 Vue 工程生成一定兼容，这些能力仍由生成链路回归验证。"
      type="info"
      show-icon
      class="ai-notice"
    />
    <a-alert
      message="使用自己的 Key 时，鉴权失败、余额不足或限流会直接提示，不会自动切换到其它 Provider 或平台 Key。平台兜底按 Provider 使用各自配置的平台 Key。"
      type="info"
      show-icon
      class="ai-notice"
    />
  </section>
</template>

<style scoped>
.ai-settings-card {
  grid-column: 1 / -1;
}
.ai-current {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 12px 14px;
  margin: 0 0 14px;
  color: #4d4a60;
  font-size: 13px;
  background: #faf9fd;
  border: 1px solid #eeeaf7;
  border-radius: 12px;
}
.ai-current strong {
  color: #252436;
}
.ai-provider {
  padding: 18px;
  margin-bottom: 14px;
  background: #fff;
  border: 1px solid #e9e6f2;
  border-radius: 14px;
}
.ai-provider--selected {
  border-color: #b9a7f0;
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
  color: #252436;
  font-size: 16px;
}
.ai-provider__meta {
  margin: 6px 0 0;
  color: #737386;
  font-size: 12px;
}
.ai-provider__status {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 24px;
  padding: 12px 0;
  color: #4d4a60;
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
  color: var(--forge-muted, #737386);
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
</style>
