<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { message } from 'ant-design-vue'
import {
  getAiAdminSettings,
  setAiPlatformFallback,
  type AiPlatformSettings,
} from '@/api/aiCredential'

const settings = ref<AiPlatformSettings | null>(null)
const loading = ref(false)
const saving = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const response = await getAiAdminSettings()
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || '读取模型设置失败')
    }
    settings.value = response.data.data
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '读取模型设置失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function toggleFallback(checked: unknown) {
  const enabled = Boolean(checked)
  if (saving.value) return
  saving.value = true
  error.value = ''
  try {
    const response = await setAiPlatformFallback(enabled)
    if (response.data.code !== 0 || !response.data.data) {
      throw new Error(response.data.message || '保存平台 Key 兜底设置失败')
    }
    settings.value = response.data.data
    message.success(enabled ? '已开启平台 Key 兜底' : '已关闭平台 Key 兜底')
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '保存平台 Key 兜底设置失败'
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <main class="admin-settings">
    <header class="settings-heading">
      <span class="eyebrow">ADMIN CONSOLE</span>
      <h1>模型设置</h1>
      <p>管理平台默认模型 Key 的兜底策略。用户自己的 Key 始终优先，平台兜底按 Provider 使用各自的平台 Key，用户 Key 调用失败时不会切换 Provider 或平台 Key。</p>
    </header>
    <a-alert v-if="error" :message="error" type="error" show-icon role="alert" />
    <section class="settings-card" aria-labelledby="fallback-title">
      <div class="card-heading">
        <span class="status-dot" :class="{ on: settings?.platformFallbackEnabled }" />
        <h2 id="fallback-title">平台 Key 兜底</h2>
      </div>
      <p class="card-description">
        用户未配置个人 Key 或主动停用个人 Key 时，是否允许使用对应 Provider 的平台默认 Key。关闭后，
        既没有个人 Key、也没有该 Provider 平台 Key 的用户无法开始新的模型任务；已经运行的任务不受影响。
      </p>
      <a-alert
        message="每个 Provider 只能使用自己配置的平台 Key。平台 Key 未配置的 Provider 不能兜底；用户自己的 Key 调用失败时不会跨 Provider 回退。"
        type="info"
        show-icon
      />
      <div class="switch-row">
        <a-switch
          :checked="Boolean(settings?.platformFallbackEnabled)"
          :loading="saving || loading"
          :disabled="loading || saving"
          aria-label="平台 Key 兜底开关"
          @change="toggleFallback"
        />
        <strong>{{ settings?.platformFallbackEnabled ? '已开启' : '已关闭' }}</strong>
      </div>
      <div v-if="settings" class="settings-facts">
        <p>BYOK 功能：<strong>{{ settings.byokEnabled ? '已开启' : '已关闭（服务端配置）' }}</strong></p>
        <p>凭据加密主密钥：<strong>{{ settings.encryptionConfigured ? '已配置' : '未配置' }}</strong></p>
        <p v-for="item in settings.providers" :key="item.provider">
          {{ item.providerLabel }} 平台 Key：<strong>{{ item.platformKeyConfigured ? '已配置' : '未配置' }}</strong>
          <span class="fact-model">{{ item.modelName }}</span>
        </p>
      </div>
      <a-alert
        message="关闭兜底后，未配置或已停用个人 Key 且对应 Provider 也没有可用平台 Key 的用户无法开始新的模型任务；用户自己的 Key 鉴权失败、余额不足或限流时，原本就不会自动切换到平台 Key。"
        type="warning"
        show-icon
      />
      <a-alert
        message="平台模型 Key 与 BYOK 主密钥只通过服务端环境变量配置，不允许写入仓库或前端。千问/OpenAI 平台 Key 分别使用 APPFORGE_QWEN_PLATFORM_API_KEY、APPFORGE_OPENAI_PLATFORM_API_KEY；DeepSeek 使用现有平台 Key 配置。"
        type="info"
        show-icon
      />
    </section>
  </main>
</template>

<style scoped>
.admin-settings {
  max-width: 860px;
  margin: 0 auto;
  padding: 36px 24px 72px;
}
.settings-heading {
  margin: 0 0 28px;
}
.eyebrow {
  color: var(--forge-accent, #6654d9);
  font-size: 11px;
  letter-spacing: 2px;
}
h1 {
  margin: 10px 0;
  font-size: 32px;
  font-weight: 650;
}
.settings-heading p,
.card-description {
  color: var(--forge-muted, #737386);
  line-height: 1.8;
}
.settings-card {
  padding: 28px;
  border: 1px solid #eae8f2;
  border-radius: 20px;
  background: white;
  box-shadow: 0 8px 32px #35266c05;
}
.card-heading {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--forge-accent, #6654d9);
}
h2 {
  margin: 0;
  font-size: 20px;
  color: #252436;
}
.card-description {
  margin: 14px 0 22px;
  font-size: 13px;
}
.status-dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #c5c2d2;
}
.status-dot.on {
  background: #17a673;
}
.switch-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 20px;
}
.settings-facts {
  padding: 12px 16px;
  margin-bottom: 16px;
  border-radius: 12px;
  background: #faf9fd;
}
.settings-facts p {
  margin: 6px 0;
  color: #4d4a60;
  font-size: 13px;
}
.fact-model {
  margin-left: 8px;
  color: #8b88a0;
  font-family: var(--forge-font-mono);
  font-size: 11px;
}
.admin-settings :deep(.ant-alert) {
  margin-top: 12px;
}
@media (max-width: 600px) {
  .admin-settings {
    padding: 24px 16px 48px;
  }
  .settings-card {
    padding: 22px;
  }
  h1 {
    font-size: 28px;
  }
}
</style>
