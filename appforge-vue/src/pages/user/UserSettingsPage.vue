<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { KeyOutlined, LockOutlined, UserOutlined } from '@ant-design/icons-vue'
import { useLoginUserStore } from '@/stores/loginUser'
import { useAccountSettings } from '@/composables/useAccountSettings'
import UserAiSettingsCard from '@/components/UserAiSettingsCard.vue'

const router = useRouter()
const store = useLoginUserStore()
const { saveNickname, changePassword } = useAccountSettings()
const activeSection = ref<'profile' | 'password' | 'ai'>('profile')
const nickname = ref('')
const savingProfile = ref(false)
const savingPassword = ref(false)
const profileError = ref('')
const passwordError = ref('')
const passwords = reactive({ oldPassword: '', newPassword: '', checkPassword: '' })
const userInitial = computed(() =>
  (store.loginUser.userName || store.loginUser.userAccount || 'A').trim().slice(0, 1).toUpperCase(),
)
watch(
  () => store.loginUser.userName,
  (value) => {
    nickname.value = value || ''
  },
  { immediate: true },
)
function clearPasswords() {
  passwords.oldPassword = ''
  passwords.newPassword = ''
  passwords.checkPassword = ''
}
function selectSection(section: 'profile' | 'password' | 'ai') {
  if (activeSection.value === 'password' && section !== 'password') clearPasswords()
  activeSection.value = section
}
onBeforeUnmount(clearPasswords)
async function submitProfile() {
  if (savingProfile.value) return
  savingProfile.value = true
  profileError.value = ''
  try {
    nickname.value = await saveNickname(nickname.value)
    message.success('昵称已更新')
  } catch (error) {
    profileError.value = error instanceof Error ? error.message : '昵称保存失败，请稍后重试'
  } finally {
    savingProfile.value = false
  }
}
async function submitPassword() {
  if (savingPassword.value) return
  savingPassword.value = true
  passwordError.value = ''
  try {
    await changePassword(passwords)
    clearPasswords()
    message.success('密码已修改，请使用新密码重新登录')
    await router.replace('/user/login')
  } catch (error) {
    passwordError.value = error instanceof Error ? error.message : '密码修改失败，请稍后重试'
  } finally {
    savingPassword.value = false
  }
}
</script>

<template>
  <main class="account-settings">
    <router-link to="/" class="back-link">← 返回创作空间</router-link>
    <header class="settings-heading">
      <span class="eyebrow">YOUR ACCOUNT</span>
      <h1>个人设置</h1>
      <p>用昵称介绍自己，让每一次创作都有你的名字。</p>
    </header>
    <div class="settings-layout">
      <aside class="settings-side">
        <div class="account-side-card">
          <a-avatar
            :src="store.loginUser.userAvatar || undefined"
            :size="42"
            :alt="store.loginUser.userName"
            class="account-avatar"
            >{{ userInitial }}</a-avatar
          >
          <div class="account-side-copy">
            <strong>{{ store.loginUser.userName || '未登录' }}</strong>
            <span>{{ store.loginUser.userAccount }}</span>
          </div>
        </div>
        <nav class="settings-nav" aria-label="设置导航">
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'profile' }"
            :aria-current="activeSection === 'profile' ? 'page' : undefined"
            @click="selectSection('profile')"
          >
            <UserOutlined />
            <span><strong>个人资料</strong><small>昵称与账号信息</small></span>
          </button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'password' }"
            :aria-current="activeSection === 'password' ? 'page' : undefined"
            @click="selectSection('password')"
          >
            <LockOutlined />
            <span><strong>修改密码</strong><small>登录安全</small></span>
          </button>
          <button
            type="button"
            :class="{ 'is-active': activeSection === 'ai' }"
            :aria-current="activeSection === 'ai' ? 'page' : undefined"
            @click="selectSection('ai')"
          >
            <KeyOutlined />
            <span><strong>模型 API Key</strong><small>Provider 与凭据</small></span>
          </button>
        </nav>
        <p class="settings-side-note">账号与模型凭据只对你可见。</p>
      </aside>
      <div class="settings-main">
      <section
        v-show="activeSection === 'profile'"
        class="settings-card"
        aria-labelledby="profile-title"
      >
        <div class="card-heading">
          <UserOutlined />
          <h2 id="profile-title">个人资料</h2>
        </div>
        <p class="card-description">昵称会显示在导航栏和你的公开作品中。</p>
        <a-form :model="{ userName: nickname }" layout="vertical" @finish="submitProfile">
          <a-form-item label="登录账号">
            <a-input :value="store.loginUser.userAccount" disabled aria-label="登录账号" />
          </a-form-item>
          <a-form-item
            name="userName"
            label="昵称"
            required
            extra="2～24 个字符，可使用中文、字母或表情。"
          >
            <a-input
              v-model:value="nickname"
              autocomplete="nickname"
              placeholder="给自己起一个昵称"
              aria-label="昵称"
            />
          </a-form-item>
          <a-alert
            v-if="profileError"
            :message="profileError"
            type="error"
            show-icon
            role="alert"
          />
          <a-button
            type="primary"
            html-type="submit"
            :loading="savingProfile"
            :disabled="savingPassword"
            >保存昵称</a-button
          >
        </a-form>
      </section>
      <section
        v-show="activeSection === 'password'"
        class="settings-card"
        aria-labelledby="password-title"
      >
        <div class="card-heading">
          <LockOutlined />
          <h2 id="password-title">修改密码</h2>
        </div>
        <p class="card-description">修改成功后需要重新登录，其他设备的旧登录状态也将失效。</p>
        <a-form :model="passwords" layout="vertical" @finish="submitPassword">
          <a-form-item name="oldPassword" label="原密码" required>
            <a-input-password
              v-model:value="passwords.oldPassword"
              autocomplete="current-password"
              placeholder="请输入原密码"
              aria-label="原密码"
            />
          </a-form-item>
          <a-form-item name="newPassword" label="新密码" required extra="8～64 位，与原密码不同。">
            <a-input-password
              v-model:value="passwords.newPassword"
              autocomplete="new-password"
              placeholder="请输入新密码"
              aria-label="新密码"
              :maxlength="64"
            />
          </a-form-item>
          <a-form-item name="checkPassword" label="确认新密码" required>
            <a-input-password
              v-model:value="passwords.checkPassword"
              autocomplete="new-password"
              placeholder="请再次输入新密码"
              aria-label="确认新密码"
              :maxlength="64"
            />
          </a-form-item>
          <a-alert
            v-if="passwordError"
            :message="passwordError"
            type="error"
            show-icon
            role="alert"
          />
          <a-button
            type="primary"
            html-type="submit"
            :loading="savingPassword"
            :disabled="savingProfile"
            >修改密码并重新登录</a-button
          >
          <p class="password-hint">
            忘记原密码？<router-link to="/user/forgot-password">前往找回密码</router-link>
          </p>
        </a-form>
      </section>
      <UserAiSettingsCard v-show="activeSection === 'ai'" />
      </div>
    </div>
  </main>
</template>

<style scoped>
.account-settings {
  max-width: 1120px;
  margin: 0 auto;
  padding: 30px 24px 72px;
}
.back-link {
  color: var(--forge-muted, var(--text-secondary));
  font-size: 13px;
}
.settings-heading {
  margin: 28px 0 26px;
}
.eyebrow {
  color: var(--forge-accent, var(--accent-brand));
  font-size: 11px;
  letter-spacing: 2px;
}
h1 {
  margin: 10px 0;
  font-size: 32px;
  font-weight: 650;
}
.settings-heading p,
.card-description,
.password-hint {
  color: var(--forge-muted, var(--text-secondary));
  line-height: 1.8;
}
.settings-layout {
  display: grid;
  grid-template-columns: 236px minmax(0, 1fr);
  align-items: stretch;
  overflow: hidden;
  background: var(--bg-surface);
  border: 1px solid var(--border-strong);
  border-radius: 22px;
  box-shadow: var(--shadow-card);
}
.settings-side {
  display: flex;
  min-width: 0;
  min-height: 620px;
  flex-direction: column;
  padding: 22px 14px 20px;
  background: var(--bg-subtle);
  border-right: 1px solid var(--border-subtle);
}
.account-side-card {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 11px;
  padding: 0 4px 17px;
  border-bottom: 1px solid var(--border-subtle);
}
.account-avatar {
  flex: 0 0 auto;
  color: var(--text-primary);
  font-size: 16px;
  font-weight: 700;
  background: var(--bg-subtle);
}
.account-side-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 3px;
}
.account-side-copy strong {
  overflow: hidden;
  color: var(--text-primary);
  font-size: 14px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.account-side-copy span {
  overflow: hidden;
  color: var(--text-muted);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.settings-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 16px;
}
.settings-nav button {
  display: flex;
  width: 100%;
  min-width: 0;
  align-items: center;
  gap: 10px;
  padding: 10px 11px;
  color: var(--text-secondary);
  text-align: left;
  cursor: pointer;
  background: transparent;
  border: 0;
  border-radius: 11px;
  transition:
    color 0.16s ease,
    background 0.16s ease;
}
.settings-nav button:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}
.settings-nav button:focus-visible {
  outline: 2px solid #b84222;
  outline-offset: 1px;
}
.settings-nav button.is-active {
  color: var(--text-primary);
  background: var(--bg-surface);
  box-shadow:
    inset 3px 0 0 var(--accent-brand),
    var(--shadow-card);
}
.settings-nav button > :deep(.anticon) {
  flex: 0 0 auto;
  font-size: 16px;
}
.settings-nav button > span {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}
.settings-nav button strong {
  font-size: 13px;
  font-weight: 600;
}
.settings-nav button small {
  color: var(--text-muted);
  font-size: 10px;
}
.settings-side-note {
  margin: auto 7px 0;
  padding-top: 20px;
  color: var(--text-muted);
  font-size: 11px;
  line-height: 1.6;
}
.settings-main {
  min-width: 0;
  min-height: 620px;
  background: var(--bg-surface);
}
.settings-main > .settings-card {
  min-height: 620px;
  padding: 24px 30px 30px;
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
}
.settings-card {
  min-width: 0;
  padding: 26px 28px;
  border: 1px solid var(--border-subtle);
  border-radius: 20px;
  background: var(--bg-surface);
  box-shadow: var(--shadow-card);
}
.card-heading {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--forge-accent, var(--accent-brand));
}
.card-heading > :deep(.anticon) {
  display: inline-grid;
  width: 30px;
  height: 30px;
  place-items: center;
  font-size: 15px;
  background: var(--accent-brand-soft);
  border-radius: 9px;
}
h2 {
  margin: 0;
  font-size: 20px;
  color: var(--text-primary);
}
.card-description {
  font-size: 13px;
  margin: 12px 0 20px;
}
.settings-card :deep(.ant-input),
.settings-card :deep(.ant-input-affix-wrapper) {
  border-radius: 10px;
}
.settings-card :deep(.ant-btn) {
  height: 40px;
  margin-top: 8px;
  border-radius: 10px;
}
.settings-card :deep(.ant-alert) {
  margin-bottom: 16px;
}
.settings-main
  section[aria-labelledby='profile-title']
  :deep(.ant-form),
.settings-main
  section[aria-labelledby='password-title']
  :deep(.ant-form) {
  max-width: 440px;
}
.password-hint {
  margin: 14px 0 0;
  font-size: 12px;
}
.password-hint a {
  color: var(--accent-brand);
}
.password-hint a:hover {
  text-decoration: underline;
}
@media (max-width: 700px) {
  .account-settings {
    padding: 24px 16px 48px;
  }
  .settings-layout {
    grid-template-columns: 1fr;
    overflow: visible;
  }
  .settings-side {
    min-height: 0;
    padding: 12px;
    border-right: 0;
    border-bottom: 1px solid var(--border-subtle);
  }
  .account-side-card,
  .settings-side-note {
    display: none;
  }
  .settings-nav {
    flex-direction: row;
    margin-top: 0;
    overflow-x: auto;
  }
  .settings-nav button {
    flex: 0 0 auto;
    width: auto;
    padding: 9px 11px;
  }
  .settings-nav button.is-active {
    box-shadow: inset 0 -3px 0 var(--accent-brand);
  }
  .settings-nav button small {
    display: none;
  }
  .settings-card {
    padding: 22px;
  }
  .settings-main {
    min-height: 0;
  }
  .settings-main > .settings-card {
    min-height: 0;
    padding: 20px 18px 24px;
  }
  h1 {
    font-size: 28px;
  }
  .card-description {
    min-height: 0;
  }
}
</style>
