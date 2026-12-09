<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { Eye, EyeOff, LoaderCircle } from 'lucide-vue-next'
import Workspace from './Workspace.vue'
import { api, roles } from './ui.js'

const data = ref(null),
  identity = ref(null),
  editing = ref(false),
  busy = ref(true)
const username = ref(''),
  password = ref(''),
  nextPassword = ref(''),
  confirm = ref('')
const error = ref(''),
  notice = ref('')
const passwordVisible = ref(false)
const passwordInput = ref(null)
const demoAccounts = ref([])
function clearSecrets() {
  passwordVisible.value = false
  password.value = ''
  nextPassword.value = ''
  confirm.value = ''
}
async function loadLoginOptions() {
  try {
    demoAccounts.value = await api('/login-options')
  } catch {
    demoAccounts.value = []
  }
}
function chooseAccount(code) {
  if (username.value !== code) {
    clearSecrets()
    error.value = ''
    notice.value = ''
    username.value = code
  }
  passwordInput.value?.focus()
}
function ended() {
  data.value = null
  identity.value = null
  editing.value = false
  clearSecrets()
}
async function refresh() {
  data.value = await api('/workspace')
}
async function resume(user) {
  identity.value = user
  username.value = user.code
  if (user.mustChange) {
    data.value = null
    editing.value = true
  } else {
    editing.value = false
    await refresh()
  }
}
async function login() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const user = await api('/login', { username: username.value, password: password.value })
    passwordVisible.value = false
    if (!user.mustChange) clearSecrets()
    await resume(user)
  } catch (e) {
    clearSecrets()
    error.value = e.message
  } finally {
    busy.value = false
  }
}
function edit() {
  clearSecrets()
  error.value = ''
  notice.value = ''
  editing.value = true
}
async function change() {
  if (busy.value) return
  error.value = ''
  notice.value = ''
  if (nextPassword.value !== confirm.value) {
    error.value = '两次输入的新密码不一致'
    return
  }
  busy.value = true
  try {
    await api('/password', { currentPassword: password.value, newPassword: nextPassword.value })
    ended()
    notice.value = '密码已更新，请使用新密码登录。'
  } catch (e) {
    if (e.status === 401) {
      try {
        await api('/me')
      } catch {}
    }
    error.value = e.message
  } finally {
    busy.value = false
  }
}
async function logout() {
  error.value = ''
  try {
    await api('/logout', {})
    ended()
    username.value = ''
    notice.value = '您已退出登录。'
    loadLoginOptions()
  } catch (e) {
    error.value = e.message
  }
}
function cancelChange() {
  clearSecrets()
  error.value = ''
  editing.value = false
}
async function restore() {
  try {
    await resume(await api('/me'))
  } catch (e) {
    if (e.status !== 401) error.value = e.message
  } finally {
    busy.value = false
  }
}
function restoredPage(event) {
  if (event.persisted) {
    ended()
    busy.value = true
    restore()
  }
}
onMounted(() => {
  window.addEventListener('session-ended', ended)
  window.addEventListener('pageshow', restoredPage)
  restore()
  loadLoginOptions()
})
onBeforeUnmount(() => {
  window.removeEventListener('session-ended', ended)
  window.removeEventListener('pageshow', restoredPage)
})
</script>
<template>
  <p v-if="data && !editing && error" class="error" role="alert">{{ error }}</p>
  <Workspace v-if="data && !editing" :db="data" :refresh="refresh" @logout="logout" @password="edit" />
  <main v-else class="login-layout">
    <section class="login-form" aria-labelledby="login-title">
      <header class="form-intro">
        <div class="brand login-brand">
          <i class="brand-mark" aria-hidden="true"></i><strong>工装台</strong>
        </div>
        <h1 id="login-title">
          {{ editing ? (identity?.mustChange ? '设置个人密码' : '修改密码') : '登录工作台' }}
        </h1>
        <p v-if="editing" id="password-help">
          {{ identity?.mustChange ? '首次登录需更换临时口令。' : '' }}新密码至少 15 个字符。
        </p>
        <p v-else>车间夹具配置管理系统</p>
      </header>
      <fieldset v-if="!editing && demoAccounts.length" class="demo-accounts">
        <legend>演示账号</legend>
        <div class="demo-account-list">
          <button
            v-for="account in demoAccounts"
            :key="account.code"
            type="button"
            :disabled="busy"
            :aria-pressed="username === account.code"
            @click="chooseAccount(account.code)"
          >
            <span>{{ roles[account.role] }}</span>
            <strong class="mono">{{ account.code }}</strong>
          </button>
        </div>
      </fieldset>
      <p v-if="notice" class="login-notice" role="status">{{ notice }}</p>
      <form @submit.prevent="editing ? change() : login()">
        <div class="login-field">
          <label for="login-account">账号</label>
          <input
            id="login-account"
            v-model.trim="username"
            :readonly="editing"
            required
            maxlength="40"
            autocomplete="username"
          />
        </div>
        <div class="login-field">
          <label for="login-password">
            {{ identity?.mustChange ? '临时口令' : editing ? '当前密码' : '密码' }}
          </label>
          <div class="input-shell">
            <input
              id="login-password"
              ref="passwordInput"
              :type="passwordVisible ? 'text' : 'password'"
              v-model="password"
              required
              autocomplete="current-password"
            />
            <button
              type="button"
              class="reveal"
              :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
              :aria-pressed="passwordVisible"
              @click="passwordVisible = !passwordVisible"
            >
              <component :is="passwordVisible ? EyeOff : Eye" :size="18" :stroke-width="1.5" />
            </button>
          </div>
        </div>
        <template v-if="editing">
          <label class="login-field"
            >新密码<input
              v-model="nextPassword"
              type="password"
              minlength="15"
              maxlength="72"
              required
              autocomplete="new-password"
              aria-describedby="password-help"
          /></label>
          <label class="login-field"
            >确认新密码<input v-model="confirm" type="password" required autocomplete="new-password"
          /></label>
        </template>
        <p v-if="error" class="error" role="alert">{{ error }}</p>
        <button class="primary login-submit" :disabled="busy">
          {{ busy ? '请稍候…' : editing ? '保存并重新登录' : '登录' }}
          <LoaderCircle v-if="busy" class="spin" :size="18" :stroke-width="1.5" aria-hidden="true" />
        </button>
        <button
          v-if="editing"
          type="button"
          class="secondary"
          :disabled="busy"
          @click="identity?.mustChange ? logout() : cancelChange()"
        >
          {{ identity?.mustChange ? '退出登录' : '返回工作台' }}
        </button>
      </form>
      <p v-if="!editing" class="login-help">
        <strong>首次登录</strong>
        <span>{{ demoAccounts.length ? '在本机运行“查看初始口令”获取临时口令。' : '使用管理员提供的临时口令。' }}</span>
      </p>
    </section>
  </main>
</template>
