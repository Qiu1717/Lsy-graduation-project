<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import {
  ArrowRight, ChevronDown, Eye, EyeOff, HardHat, LoaderCircle, LockKeyhole,
  ShieldCheck, UserRound, Wrench,
} from 'lucide-vue-next'
import Workspace from './Workspace.vue'
import { api, roles, setAccount } from './ui.js'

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
const roleIcons = { ADMIN: ShieldCheck, MANAGER: Wrench, OPERATOR: HardHat }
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
  setAccount('')
  data.value = null
  identity.value = null
  editing.value = false
  clearSecrets()
}
function expired() {
  if (!identity.value) return
  ended()
  notice.value = ''
  error.value = '登录已过期或账号状态已变更，请重新登录。'
}
async function refresh() {
  const user = identity.value
  const next = await api('/workspace')
  if (user !== identity.value) return
  if (next.user.code !== user.code || next.user.role !== user.role) {
    expired()
    throw new Error('当前浏览器已切换账号，请重新登录。')
  }
  data.value = next
}
async function resume(user) {
  setAccount(user.code)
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
  window.addEventListener('session-ended', expired)
  window.addEventListener('pageshow', restoredPage)
  restore()
  loadLoginOptions()
})
onBeforeUnmount(() => {
  window.removeEventListener('session-ended', expired)
  window.removeEventListener('pageshow', restoredPage)
})
</script>
<template>
  <p v-if="data && !editing && error" class="error" role="alert">{{ error }}</p>
  <Workspace v-if="data && !editing" :key="data.user.code" :db="data" :refresh="refresh" @logout="logout" @password="edit" />
  <main v-else class="login-layout">
    <section class="login-scene" aria-labelledby="system-name">
      <div class="brand"><i class="brand-mark" aria-hidden="true"></i><strong>工装台</strong></div>
      <div class="scene-title">
        <h2 id="system-name">车间夹具<wbr />配置管理系统</h2>
        <p>按工单匹配夹具，追踪每件工装的领用、归还与维修</p>
      </div>
      <figure class="assembly">
        <img src="./assets/fixture-assembly.webp" width="2250" height="1625" alt="夹具装配分解图" />
        <span class="assembly-ring">定位环</span>
        <span class="assembly-plate">压紧环</span>
        <span class="assembly-base">底板</span>
      </figure>
    </section>
    <section class="login-form" aria-labelledby="login-title">
      <header class="form-intro">
        <h1 id="login-title">
          {{ editing ? (identity?.mustChange ? '设置个人密码' : '修改密码') : '登录工作台' }}
        </h1>
        <p v-if="editing" id="password-help">
          {{ identity?.mustChange ? '首次登录需更换临时口令。' : '' }}新密码至少 15 个字符，UTF-8 编码后最多 72 字节。
        </p>
        <p v-else>请使用您的车间账号登录</p>
      </header>
      <p v-if="notice" class="login-notice" role="status">{{ notice }}</p>
      <form @submit.prevent="editing ? change() : login()">
        <div class="login-field">
          <label for="login-account">账号</label>
          <div class="input-shell">
            <UserRound :size="18" :stroke-width="1.5" aria-hidden="true" />
            <input
              id="login-account"
              v-model.trim="username"
              :readonly="editing"
              required
              maxlength="40"
              autocomplete="username"
              placeholder="请输入账号"
            />
          </div>
        </div>
        <div class="login-field">
          <label for="login-password">
            {{ identity?.mustChange ? '临时口令' : editing ? '当前密码' : '密码' }}
          </label>
          <div class="input-shell">
            <LockKeyhole :size="18" :stroke-width="1.5" aria-hidden="true" />
            <input
              id="login-password"
              ref="passwordInput"
              :type="passwordVisible ? 'text' : 'password'"
              v-model="password"
              required
              autocomplete="current-password"
              :placeholder="identity?.mustChange ? '请输入临时口令' : '请输入密码'"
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
          <ArrowRight v-else :size="18" :stroke-width="1.5" aria-hidden="true" />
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
      <fieldset v-if="!editing && demoAccounts.length" class="demo-accounts">
        <legend>选择演示账号</legend>
        <div class="demo-account-list">
          <button
            v-for="account in demoAccounts"
            :key="account.code"
            type="button"
            :disabled="busy"
            :aria-pressed="username === account.code"
            @click="chooseAccount(account.code)"
          >
            <component :is="roleIcons[account.role]" :size="18" :stroke-width="1.5" aria-hidden="true" />
            <span>{{ roles[account.role] }}</span>
            <small class="mono">{{ account.code }}</small>
          </button>
        </div>
      </fieldset>
      <details v-if="!editing" class="login-help">
        <summary>首次登录如何获取口令？<ChevronDown :size="16" :stroke-width="1.5" aria-hidden="true" /></summary>
        <p>{{ demoAccounts.length ? '在项目目录运行“查看初始口令”，输入演示账号即可查看。' : '请向系统管理员获取临时口令。' }}已改密的账号请使用当前密码。</p>
      </details>
    </section>
  </main>
</template>
