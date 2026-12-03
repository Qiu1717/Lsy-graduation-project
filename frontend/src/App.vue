<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import {
  ArrowRight,
  Eye,
  EyeOff,
  KeyRound,
  LockKeyhole,
  LoaderCircle,
  Monitor,
  UserRound,
} from 'lucide-vue-next'
import Workspace from './Workspace.vue'
import { api } from './ui.js'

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
function clearSecrets() {
  passwordVisible.value = false
  password.value = ''
  nextPassword.value = ''
  confirm.value = ''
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
    <header class="login-bar">
      <div class="brand"><i class="brand-mark" aria-hidden="true"></i><strong>工装台</strong></div>
      <span class="environment"><Monitor :size="15" />本地工作空间</span>
    </header>
    <div class="login-spread">
      <section class="login-story" aria-labelledby="product-title">
        <div class="story-body">
          <h1 id="product-title">车间夹具<br />配置管理系统</h1>
          <p>按工单分配夹具，追溯每件工装的使用与维护。</p>
        </div>
      </section>
      <section class="login-form" aria-labelledby="login-title">
        <div class="form-intro">
          <span class="form-symbol" aria-hidden="true"><LockKeyhole :size="25" :stroke-width="1.65" /></span>
          <h2 id="login-title">
            {{ editing ? (identity?.mustChange ? '设置个人密码' : '修改密码') : '登录工作台' }}
          </h2>
          <p>
            {{
              editing ? '新密码至少 15 个字符，建议使用一段容易记住的长短语。' : '请使用您的车间账号登录。'
            }}
          </p>
        </div>
        <p v-if="notice" class="login-notice" role="status">{{ notice }}</p>
        <form @submit.prevent="editing ? change() : login()">
          <div class="login-field">
            <label for="login-account">账号</label>
            <div class="input-shell">
              <UserRound :size="18" aria-hidden="true" /><input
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
            <label for="login-password">{{ editing ? '当前密码或临时口令' : '密码' }}</label>
            <div class="input-shell">
              <LockKeyhole :size="18" aria-hidden="true" />
              <input
                id="login-password"
                :type="passwordVisible ? 'text' : 'password'"
                v-model="password"
                required
                autocomplete="current-password"
                placeholder="请输入密码"
              />
              <button
                type="button"
                class="reveal"
                :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
                :aria-pressed="passwordVisible"
                @click="passwordVisible = !passwordVisible"
              >
                <component :is="passwordVisible ? EyeOff : Eye" :size="18" />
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
            /></label>
            <label class="login-field"
              >确认新密码<input v-model="confirm" type="password" required autocomplete="new-password"
            /></label>
          </template>
          <p v-if="error" class="error" role="alert">{{ error }}</p>
          <button class="primary login-submit" :disabled="busy">
            {{ busy ? '请稍候…' : editing ? '保存并重新登录' : '登录' }}
            <component :is="busy ? LoaderCircle : ArrowRight" :size="18" :class="{ spin: busy }" />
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
        <div v-if="!editing" class="login-help">
          <KeyRound :size="17" aria-hidden="true" />
          <p><strong>首次登录</strong>内置账号的临时口令可通过本机的“查看初始口令”工具获取。</p>
        </div>
      </section>
    </div>
  </main>
</template>
