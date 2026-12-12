<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  CalendarDays,
  ChartColumn,
  Check,
  ChevronRight,
  ClipboardList,
  KeyRound,
  Layers3,
  LayoutDashboard,
  LogOut,
  MapPin,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  Search,
  UsersRound,
  X,
} from 'lucide-vue-next'
import Dialogs from './Dialogs.vue'
import FixtureStatistics from './FixtureStatistics.vue'
import StationBoard from './StationBoard.vue'
import { operatorTasks, stationOverview } from './workbench.js'
import { api, roles, states, phases, nameOf, stamp, duration, accountActions } from './ui.js'
const props = defineProps({ db: Object, refresh: Function })
defineEmits(['logout', 'password'])
const page = ref('工作台'),
  navOpen = ref(false),
  query = ref(''),
  filter = ref(''),
  dialog = ref(null),
  toast = ref('')
const sidebar = ref(null), mobileToggle = ref(null), pageTitle = ref(null)
const collapsed = ref(false)
const mobileWidth = window.matchMedia('(max-width: 720px)')
let timer
function inform(msg) {
  toast.value = msg
  clearTimeout(timer)
  timer = setTimeout(() => (toast.value = ''), 3500)
}
const manager = computed(() => props.db.user.role === 'MANAGER'),
  admin = computed(() => props.db.user.role === 'ADMIN')
const overview = computed(() => stationOverview(props.db))
const tasks = computed(() => operatorTasks(props.db))
const byRole = computed(() => Object.entries(roles).map(([key, label]) => ({
  label, count: props.db.accounts.filter(a => a.role === key).length,
})))
const nav = computed(() => [
  { name: '工作台', icon: LayoutDashboard, group: '车间业务' },
  { name: '工单管理', icon: ClipboardList },
  { name: '夹具台账', icon: Layers3 },
  ...(admin.value || manager.value ? [{ name: '夹具统计', icon: ChartColumn }] : []),
  { name: '工位与型号', icon: MapPin, group: '基础管理' },
  ...(admin.value ? [{ name: '账号管理', icon: UsersRound }] : []),
])
const hints = {
  工单管理: '按目标工位和型号匹配夹具，跟踪工单进度',
  夹具台账: '按实物编号查询位置、状态和流转履历',
  夹具统计: '按型号对比闲置、待领、借出和维修时长',
  工位与型号: '查询工位资料与夹具适配范围',
  账号管理: '查询使用人员，管理角色与登录状态',
}
const counts = computed(() =>
  Object.fromEntries(
    Object.keys(states).map((k) => [k, props.db.fixtures.filter((f) => f.state === k).length]),
  ),
)
function share(key) {
  const total = props.db.fixtures.length
  return total ? Number(((100 * counts.value[key]) / total).toFixed(1)) : 0
}
const selectedState = ref('')
const ringBackground = computed(() => {
  const total = props.db.fixtures.length
  if (!total) return 'var(--line)'
  let end = 0
  const slices = []
  for (const [key, count] of Object.entries(counts.value)) {
    if (!count) continue
    const start = end
    end += count
    const color = selectedState.value && selectedState.value !== key ? 'var(--line)' : 'var(--' + key + ')'
    slices.push(`${color} ${start / total * 100}% ${end / total * 100}%`)
  }
  return 'conic-gradient(' + slices.join(', ') + ')'
})
const pendingCount = computed(() => props.db.orders.filter((o) => o.status === 'PENDING').length)
const queue = computed(() =>
  [
    ...props.db.orders.filter((o) => o.status === 'PENDING'),
    ...props.db.orders.filter((o) => o.status !== 'PENDING'),
  ].slice(0, 5),
)
const metrics = computed(() => [
  {
    label: '夹具总数',
    value: props.db.fixtures.length,
    unit: '件',
    target: '夹具台账',
    key: '',
  },
  {
    label: '空闲可用',
    value: counts.value.IDLE,
    unit: '件',
    target: '夹具台账',
    key: 'IDLE',
  },
  {
    label: '待分配工单',
    value: pendingCount.value,
    unit: '张',
    target: '工单管理',
    key: 'PENDING',
  },
  {
    label: '维护中',
    value: counts.value.MAINTENANCE,
    unit: '件',
    target: '夹具台账',
    key: 'MAINTENANCE',
  },
])
const today = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' }).format(
  new Date(),
)
const matches = (...v) => v.join(' ').toLowerCase().includes(query.value.trim().toLowerCase())
const fixtureModel = ref('')
const fixtureStation = ref('')
const fixtureLocation = ref('')
const idleDays = ref('')
const ledgerPage = ref(1)
const ledger = ref(null)
const ledgerLoading = ref(false)
const ledgerError = ref('')
const ledgerRetry = ref(0)
const ledgerPages = computed(() => Math.ceil((ledger.value?.total || 0) / (ledger.value?.size || 12)))
const ledgerTotal = computed(() => Object.values(ledger.value?.counts || {}).reduce((sum, count) => sum + count, 0))
const idleValid = computed(() => idleDays.value === '' ||
  (Number.isInteger(idleDays.value) && idleDays.value >= 0 && idleDays.value <= 3650))

watch([query, filter, fixtureModel, fixtureStation, fixtureLocation, idleDays], () => { ledgerPage.value = 1 })
watch([page, query, filter, fixtureModel, fixtureStation, fixtureLocation, idleDays, ledgerPage, () => props.db, ledgerRetry],
  (_, __, onCleanup) => {
    if (page.value !== '夹具台账') return
    let current = true
    ledgerLoading.value = idleValid.value
    ledgerError.value = idleValid.value ? '' : '连续闲置天数须为 0 至 3650 之间的整数'
    if (!idleValid.value) {
      ledger.value = null
      return
    }
    const timer = setTimeout(async () => {
      const params = new URLSearchParams({ page: String(ledgerPage.value) })
      for (const [key, value] of Object.entries({
        keyword: query.value.trim(),
        state: filter.value,
        station: fixtureStation.value,
        model: fixtureModel.value,
        location: fixtureLocation.value.trim(),
        idleDays: idleDays.value,
      })) {
        if (value) params.set(key, value)
      }
      try {
        const result = await api('/fixtures?' + params)
        if (current) ledger.value = result
      } catch (error) {
        if (current) {
          ledger.value = null
          ledgerError.value = error.message
        }
      } finally {
        if (current) ledgerLoading.value = false
      }
    }, 150)
    onCleanup(() => {
      current = false
      clearTimeout(timer)
    })
  },
)
function idleDuration(since, measuredAt) {
  if (!since) return '—'
  const seconds = Math.max(0, Math.floor((Date.parse(measuredAt + 'Z') - Date.parse(since + 'Z')) / 1000))
  return duration(seconds)
}
const accounts = computed(() =>
  props.db.accounts.filter((a) =>
    (!filter.value || (a.enabled ? 'enabled' : 'disabled') === filter.value) &&
    matches(a.code, a.name, roles[a.role]),
  ),
)
const accountsPage = ref(1)
const accountsPageSize = 12
const accountsPages = computed(() => Math.max(1, Math.ceil(accounts.value.length / accountsPageSize)))
const pageAccounts = computed(() => {
  const start = (accountsPage.value - 1) * accountsPageSize
  return accounts.value.slice(start, start + accountsPageSize)
})
watch([query, filter], () => { accountsPage.value = 1 })
watch(accountsPages, (pages) => { accountsPage.value = Math.min(accountsPage.value, pages) })
const orders = computed(() =>
  props.db.orders.filter(
    (o) =>
      (!filter.value || filter.value === o.status) &&
      matches(o.code, o.station, nameOf(props.db.stations, o.station), nameOf(props.db.accounts, o.operator)),
  ),
)
const stations = computed(() => props.db.stations.filter((s) => matches(s.code, s.name)))
const models = computed(() => props.db.models.filter((m) => matches(m.code, m.name, fit(m.code, props.db.modelFits))))
function open(kind, item = null, fixtureCode) {
  dialog.value = { kind, item, fixtureCode }
}
function showStation(code) {
  go('夹具台账')
  fixtureStation.value = code
}
async function openNav() {
  navOpen.value = true
  await nextTick()
  sidebar.value?.querySelector('[aria-current="page"]')?.focus()
}
async function closeNav() {
  navOpen.value = false
  await nextTick()
  mobileToggle.value?.focus()
}
function keepNavFocus(event) {
  if (!navOpen.value) return
  const buttons = sidebar.value.querySelectorAll('button:not(:disabled)')
  const first = buttons[0]
  const last = buttons[buttons.length - 1]
  if (event.target !== (event.shiftKey ? first : last)) return
  event.preventDefault()
  const destination = event.shiftKey ? last : first
  destination.focus()
}
function syncNav(event) {
  if (!event.matches) navOpen.value = false
}
onMounted(() => mobileWidth.addEventListener('change', syncNav))
onBeforeUnmount(() => {
  mobileWidth.removeEventListener('change', syncNav)
  clearTimeout(timer)
})
async function go(name, key = '') {
  selectedState.value = ''
  page.value = name
  filter.value = key
  query.value = ''
  fixtureModel.value = ''
  fixtureStation.value = ''
  fixtureLocation.value = ''
  idleDays.value = ''
  ledgerPage.value = 1
  navOpen.value = false
  await nextTick()
  pageTitle.value?.focus()
}
function demand(code) {
  return props.db.lines.filter((l) => l.orderCode === code)
}
function fit(code, list) {
  return list
    .filter((f) => f.owner === code)
    .map((f) => f.station)
    .join(' / ')
}
const newKind = computed(
  () =>
    ({ 工作台: 'order', 工单管理: 'order', 夹具台账: 'fixture', 工位与型号: 'station', 账号管理: 'account' })[
      page.value
    ],
)
const newLabel = { order: '登记工单', fixture: '登记夹具', station: '新增工位', account: '新增账号' }
watch(
  () => props.db.user.role,
  () => go('工作台'),
)
</script>
<template>
  <div class="shell" :class="{ collapsed }">
    <div v-if="navOpen" class="scrim" aria-hidden="true" @click="closeNav"></div>
    <aside
      id="work-nav"
      ref="sidebar"
      :class="['sidebar', { show: navOpen }]"
      :role="navOpen ? 'dialog' : undefined"
      :aria-modal="navOpen || undefined"
      :aria-label="navOpen ? '导航菜单' : undefined"
      @keydown.esc="navOpen && closeNav()"
      @keydown.tab="keepNavFocus"
    >
      <div class="brand">
        <i class="brand-mark" aria-hidden="true"></i>
        <strong>工装台</strong>
        <button v-if="navOpen" class="nav-close" aria-label="关闭导航" @click="closeNav">
          <X :size="18" :stroke-width="1.5" aria-hidden="true" />
        </button>
      </div>
      <nav aria-label="主导航">
        <template v-for="n in nav" :key="n.name">
          <span v-if="n.group" class="nav-group">{{ n.group }}</span>
          <button
            :aria-current="page === n.name ? 'page' : undefined"
            :aria-label="n.name"
            :title="collapsed ? n.name : undefined"
            :class="{ active: page === n.name }"
            @click="go(n.name)"
          >
            <component :is="n.icon" :size="18" :stroke-width="1.5" aria-hidden="true" />
            <span>{{ n.name }}</span>
            <small v-if="manager && n.name === '工单管理' && pendingCount" class="pending-count" title="待分配工单">
              {{ pendingCount }}
            </small>
          </button>
        </template>
      </nav>
      <div class="sidebar-bottom">
        <button class="person" :aria-label="db.user.name + '，' + roles[db.user.role] + '，个人资料'" title="个人资料" @click="open('profile')">
          <span class="avatar">{{ db.user.name.slice(0, 1) }}</span>
          <span class="person-info">
            <strong>{{ db.user.name }}</strong>
            <small>{{ roles[db.user.role] }}</small>
          </span>
          <ChevronRight :size="16" :stroke-width="1.5" aria-hidden="true" />
        </button>
        <div class="account-tools">
          <button class="switch" aria-label="修改密码" title="修改密码" @click="$emit('password')">
            <KeyRound :size="16" :stroke-width="1.5" /><span>修改密码</span>
          </button>
          <button class="switch" aria-label="退出登录" title="退出登录" @click="$emit('logout')">
            <LogOut :size="16" :stroke-width="1.5" /><span>退出登录</span>
          </button>
        </div>
      </div>
    </aside>
    <div class="main" :inert="navOpen">
      <header class="bar">
        <button
          class="rail-toggle"
          :aria-label="collapsed ? '展开侧边栏' : '收起侧边栏'"
          :title="collapsed ? '展开侧边栏' : '收起侧边栏'"
          aria-controls="work-nav"
          :aria-expanded="!collapsed"
          @click="collapsed = !collapsed"
        >
          <component :is="collapsed ? PanelLeftOpen : PanelLeftClose" :size="18" :stroke-width="1.5" />
        </button>
        <button
          class="mobile-toggle"
          ref="mobileToggle"
          @click="openNav"
          aria-label="打开导航"
          aria-controls="work-nav"
          :aria-expanded="navOpen"
        >
          <Menu :size="18" :stroke-width="1.5" aria-hidden="true" />
        </button>
        <span class="system-title">车间夹具配置管理系统</span>
        <span class="date"><CalendarDays :size="16" :stroke-width="1.5" />{{ today }}</span>
      </header>
      <main class="canvas">
        <div class="page-head">
          <div>
            <h1 ref="pageTitle" tabindex="-1">{{ page === '工作台' ? '车间工作台' : page }}</h1>
            <p v-if="hints[page]">{{ hints[page] }}</p>
          </div>
          <div class="head-tools">
            <button v-if="(manager && newKind) || (admin && page === '账号管理')" class="primary" @click="open(newKind)">
              <Plus :size="16" :stroke-width="1.5" />{{ newLabel[newKind] }}
            </button>
          </div>
        </div>
        <template v-if="page === '工作台'">
          <div v-if="admin" class="board-grid">
            <section class="panel">
              <div class="panel-head">
                <h2>最近账号变更</h2>
                <button class="link" @click="go('账号管理')">管理账号<ChevronRight :size="16" /></button>
              </div>
              <div v-for="entry in db.accountChanges" :key="entry.id" class="work-row">
                <button class="code-link" @click="open('accountHistory', db.accounts.find(a => a.code === entry.accountCode))">{{ entry.accountCode }}</button>
                <span>{{ accountActions[entry.actionName] }} · {{ nameOf(db.accounts, entry.actor) }}</span>
                <time :datetime="entry.happened">{{ stamp(entry.happened) }}</time>
              </div>
              <p v-if="!db.accountChanges?.length" class="empty">暂无账号变更记录</p>
            </section>
            <section class="panel">
              <div class="panel-head"><h2>角色分布</h2><span class="muted">共 {{ db.accounts.length }} 个账号</span></div>
              <div v-for="role in byRole" :key="role.label" class="work-row">
                <span>{{ role.label }}</span><b class="quantity">{{ role.count }} 人</b>
              </div>
            </section>
          </div>
          <section v-else-if="!manager" class="panel tasks">
            <div class="panel-head">
              <h2>我的领还任务</h2>
              <button class="link" @click="go('工单管理')">我的工单<ChevronRight :size="16" /></button>
            </div>
            <div v-for="f in tasks" :key="f.code" class="work-row">
              <span :class="['badge', f.state]">{{ f.state === 'ALLOCATED' ? '待领用' : '待归还' }}</span>
              <button class="code-link" @click="open('history', f)">{{ f.code }}</button>
              <span>{{ nameOf(db.models, f.model) }} · {{ f.order.code }}</span>
              <span>{{ f.location }}{{ f.state === 'ALLOCATED' ? ' → 工位 ' + f.order.station : '' }}</span>
              <button class="secondary" @click="open('job', f.order, f.code)">{{ f.state === 'ALLOCATED' ? '办理领用' : '登记归还' }}</button>
            </div>
            <p v-if="!tasks.length" class="empty">暂无待领或待还夹具</p>
          </section>
          <div v-if="manager" class="metrics" role="group" aria-label="工作台指标">
            <button
              v-for="m in metrics"
              class="metric"
              @click="go(m.target, m.key)"
              :key="m.label"
            >
              <span class="metric-label">{{ m.label }}</span>
              <span class="metric-value"><strong>{{ m.value }}</strong><small>{{ m.unit }}</small></span>
              <ChevronRight class="metric-arrow" :size="16" :stroke-width="1.5" aria-hidden="true" />
            </button>
          </div>
          <div v-if="manager" class="board-grid">
            <section class="panel queue">
              <div class="panel-head">
                <h2>工单队列</h2>
                <button class="link" @click="go('工单管理')">全部工单<ChevronRight :size="16" :stroke-width="1.5" /></button>
              </div>
              <div class="table-scroll">
                <table>
                  <thead>
                    <tr>
                      <th>工单编号</th>
                      <th>目标工位</th>
                      <th>需求</th>
                      <th>状态</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="o in queue" :key="o.code">
                      <td>
                        <button class="code-link" @click="open('job', o)">
                          {{ o.code }}<ChevronRight :size="16" :stroke-width="1.5" aria-hidden="true" />
                        </button>
                      </td>
                      <td>
                        <span class="station-code">{{ o.station }}</span
                        >{{ nameOf(db.stations, o.station) }}
                      </td>
                      <td class="demand">
                        <span v-for="line in demand(o.code)" :key="line.model">
                          {{ line.model }} 型 × <b class="quantity">{{ line.quantity }}</b>
                        </span>
                      </td>
                      <td>
                        <span :class="['badge', o.status]">{{ phases[o.status] }}</span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <p v-if="!db.orders.length" class="empty">暂无工单</p>
            </section>
            <section class="panel state-panel">
              <div class="panel-head">
                <h2>夹具状态分布</h2>
                <button class="link" @click="go('夹具台账')">查看台账<ChevronRight :size="16" :stroke-width="1.5" /></button>
              </div>
              <div class="distribution">
                <div class="status-ring" aria-hidden="true" :style="{ background: ringBackground }">
                  <div>
                    <strong>{{ selectedState ? counts[selectedState] : db.fixtures.length }}</strong>
                    <span>{{ states[selectedState] || '夹具总数' }}</span>
                  </div>
                </div>
                <div class="legend">
                  <button v-for="(label, key) in states" :key="key"
                    @mouseenter="selectedState = key" @mouseleave="selectedState = ''"
                    @focus="selectedState = key" @blur="selectedState = ''"
                    @click="go('夹具台账', key)">
                    <i :class="key" aria-hidden="true"></i><span>{{ label }}</span
                    ><small>{{ share(key) }}%</small><b class="quantity">{{ counts[key] }} 件</b>
                  </button>
                </div>
              </div>
            </section>
          </div>
          <StationBoard v-if="manager" :stations="overview" compact @open="open" @ledger="showStation" @all="go('工位与型号')" />
          <section class="panel activity">
            <div class="panel-head">
              <h2>最近流转</h2>
              <span class="muted">最新 {{ Math.min(5, db.recent.length) }} 条</span>
            </div>
            <ul v-if="db.recent.length" class="activity-list">
              <li v-for="e in db.recent.slice(0, 5)" :key="e.id">
                <span :class="['activity-marker', e.toState]" aria-hidden="true"></span>
                <button
                  class="code-link"
                  @click="
                    open(
                      'history',
                      db.fixtures.find((f) => f.code === e.fixture),
                    )
                  "
                >
                  {{ e.fixture }}
                </button>
                <strong>{{ e.actionName }}</strong
                ><span :class="['badge', e.toState]">{{ states[e.toState] }}</span
                ><span class="actor">{{ nameOf(db.accounts, e.actor) }}</span
                ><time :datetime="e.happened">{{ stamp(e.happened) }}</time>
              </li>
            </ul>
            <p v-else class="empty">暂无流转记录</p>
          </section>
        </template>
        <FixtureStatistics v-if="page === '夹具统计'" :models="db.models" :stations="db.stations"
          @fixture="code => open('history', db.fixtures.find(f => f.code === code))" />
        <StationBoard v-if="page === '工位与型号' && (manager || admin)" :stations="overview" @open="open" @ledger="showStation" />
        <section v-if="page === '夹具台账' || page === '工单管理'" class="panel registry">
          <div class="toolbar">
            <div class="tabs" role="group" aria-label="筛选状态">
              <button
                v-for="(label, id) in { '': '全部', ...(page === '夹具台账' ? states : phases) }"
                :key="id"
                :aria-pressed="id === filter"
                :aria-label="label"
                :aria-description="page === '夹具台账' && ledger ? (id ? ledger.counts[id] : ledgerTotal) + ' 件' : undefined"
                @click="filter = id"
              >
                {{ label }}
                <span v-if="page === '夹具台账' && ledger">
                  {{ id ? ledger.counts[id] : ledgerTotal }}
                </span>
              </button>
            </div>
            <div class="search">
              <Search :size="16" :stroke-width="1.5" aria-hidden="true" /><input
                v-model="query"
                :placeholder="page === '夹具台账' ? '搜索夹具、型号、工位或位置' : '搜索工单、工位或操作员'"
                aria-label="搜索"
                :maxlength="page === '夹具台账' ? 80 : undefined"
              />
            </div>
          </div>
          <div v-if="page === '夹具台账'" class="ledger-filters">
            <label>型号
              <select v-model="fixtureModel" aria-label="型号">
                <option value="">全部型号</option>
                <option v-for="m in db.models" :key="m.code" :value="m.code">{{ m.code }} · {{ m.name }}</option>
              </select>
            </label>
            <label>适配工位
              <select v-model="fixtureStation" aria-label="适配工位">
                <option value="">全部工位</option>
                <option v-for="s in db.stations" :key="s.code" :value="s.code">{{ s.code }} · {{ s.name }}</option>
              </select>
            </label>
            <label>存放位置
              <input v-model="fixtureLocation" maxlength="80" placeholder="不限" />
            </label>
            <label>最少连续闲置天数
              <input v-model.number="idleDays" type="number" min="0" max="3650" step="1" placeholder="不限" />
            </label>
            <button v-if="filter || query || fixtureModel || fixtureStation || fixtureLocation || idleDays" class="link" @click="go('夹具台账')">
              清空筛选
            </button>
          </div>
          <div class="table-scroll">
            <table v-if="page === '夹具台账'" :aria-busy="ledgerLoading">
              <thead>
                <tr>
                  <th>实物编号</th>
                  <th>夹具型号</th>
                  <th>适配工位</th>
                  <th>当前位置</th>
                  <th>状态</th>
                  <th>占用工单</th>
                  <th>连续闲置</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="f in ledger?.rows" :key="f.code">
                  <td class="mono record-code">{{ f.code }}</td>
                  <td data-label="夹具型号">{{ f.model }} · {{ f.modelName }}</td>
                  <td data-label="适配工位">{{ fit(f.code, ledger.fits) || '暂无' }}</td>
                  <td data-label="当前位置">{{ f.location }}</td>
                  <td class="record-status">
                    <span :class="['badge', f.state]">{{ states[f.state] }}</span>
                  </td>
                  <td data-label="占用工单" class="mono">{{ f.orderCode || '—' }}</td>
                  <td data-label="连续闲置">{{ idleDuration(f.idleSince, ledger.measuredAt) }}</td>
                  <td class="record-action">
                    <button class="link" :aria-label="'查看详情 ' + f.code" @click="open('history', f)">
                      查看详情<ChevronRight :size="16" :stroke-width="1.5" aria-hidden="true" />
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
            <table v-else>
              <thead>
                <tr>
                  <th>工单编号</th>
                  <th>目标工位</th>
                  <th>需求明细</th>
                  <th>操作员</th>
                  <th>状态</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="o in orders" :key="o.code">
                  <td class="mono record-code">{{ o.code }}</td>
                  <td data-label="目标工位">{{ o.station }} · {{ nameOf(db.stations, o.station) }}</td>
                  <td data-label="需求明细" class="demand">
                    <span v-for="line in demand(o.code)" :key="line.model">
                      {{ line.model }} 型 × <b class="quantity">{{ line.quantity }}</b>
                    </span>
                  </td>
                  <td data-label="操作员">{{ nameOf(db.accounts, o.operator) }}</td>
                  <td class="record-status">
                    <span :class="['badge', o.status]">{{ phases[o.status] }}</span>
                  </td>
                  <td class="record-action">
                    <button class="link" @click="open('job', o)">
                      {{ o.status === 'PENDING' && manager ? '匹配分配' : '查看详情' }}
                      <ChevronRight :size="16" :stroke-width="1.5" aria-hidden="true" />
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-if="page === '夹具台账'" class="table-foot ledger-footer">
            <span role="status">{{ ledgerLoading ? '正在查询…' : ledgerError ? '' : ledger?.total ? '共 ' + ledger.total + ' 条记录' : '没有匹配的记录' }}</span>
            <p v-if="ledgerError" class="error" role="alert">{{ ledgerError }}</p>
            <button v-if="ledgerError && idleValid" class="link" @click="ledgerRetry++">重试</button>
            <nav v-if="ledgerPages > 1" aria-label="夹具台账分页" class="ledger-pages">
              <button class="mini" :disabled="ledgerLoading || ledger.page <= 1" @click="ledgerPage = ledger.page - 1">上一页</button>
              <span>第 {{ ledger.page }} / {{ ledgerPages }} 页</span>
              <button class="mini" :disabled="ledgerLoading || ledger.page >= ledgerPages" @click="ledgerPage = ledger.page + 1">下一页</button>
            </nav>
          </div>
          <div v-else class="table-foot" role="status">{{ orders.length ? '共 ' + orders.length + ' 条记录' : '没有匹配的记录' }}</div>
        </section>
        <div v-if="page === '工位与型号'" class="catalog">
          <div class="catalog-search search">
            <Search :size="16" :stroke-width="1.5" aria-hidden="true" />
            <input v-model="query" aria-label="搜索工位或型号" placeholder="搜索工位或型号" />
          </div>
          <section class="panel">
            <div class="panel-head">
              <h2>工位资料</h2>
            </div>
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>编号</th>
                    <th>工位名称</th>
                    <th>状态</th>
                    <th v-if="manager">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="s in stations" :key="s.code">
                    <td class="mono">{{ s.code }}</td>
                    <td>{{ s.name }}</td>
                    <td><span :class="['badge', s.enabled ? 'IDLE' : 'CANCELLED']">{{ s.enabled ? '已启用' : '已停用' }}</span></td>
                    <td v-if="manager"><button class="link" :aria-label="'编辑工位 ' + s.code" @click="open('editStation', s)">编辑</button></td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-if="!stations.length" class="empty">{{ db.stations.length ? '没有匹配的工位' : '尚未登记工位' }}</p>
          </section>
          <section class="panel">
            <div class="panel-head">
              <h2>夹具型号</h2>
              <button v-if="manager" class="link" @click="open('model')"><Plus :size="16" :stroke-width="1.5" />新增型号</button>
            </div>
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>型号</th>
                    <th>名称</th>
                    <th>适配工位</th>
                    <th v-if="manager">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="m in models" :key="m.code">
                    <td class="mono">{{ m.code }}</td>
                    <td>{{ m.name }}</td>
                    <td>{{ fit(m.code, db.modelFits) }}</td>
                    <td v-if="manager"><button class="link" :aria-label="'编辑型号 ' + m.code" @click="open('editModel', m)">编辑</button></td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-if="!models.length" class="empty">{{ db.models.length ? '没有匹配的型号' : '尚未登记夹具型号' }}</p>
          </section>
        </div>
        <section v-if="page === '账号管理'" class="panel registry accounts">
          <div class="panel-head">
            <h2>使用人员</h2>
          </div>
          <div class="toolbar">
            <div class="tabs" role="group" aria-label="账号状态">
              <button v-for="(label, key) in { '': '全部', enabled: '已启用', disabled: '已停用' }" :key="key"
                :aria-pressed="filter === key" @click="filter = key">{{ label }}</button>
            </div>
            <div class="search">
              <Search :size="16" :stroke-width="1.5" aria-hidden="true" />
              <input v-model="query" aria-label="搜索账号" placeholder="搜索账号、姓名或角色" />
            </div>
          </div>
          <div class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>账号</th>
                  <th>姓名</th>
                  <th>角色</th>
                  <th>状态</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="a in pageAccounts" :key="a.code">
                  <td class="mono record-code">{{ a.code }}</td>
                  <td data-label="姓名">{{ a.name }}</td>
                  <td data-label="角色">{{ roles[a.role] }}</td>
                  <td data-label="状态"><span :class="['badge', a.enabled ? 'IDLE' : 'CANCELLED']">{{ a.enabled ? '已启用' : '已停用' }}</span></td>
                  <td class="record-action">
                    <div class="account-actions">
                      <template v-if="db.user.code !== a.code">
                        <button class="link" @click="open('editAccount', a)">编辑资料</button>
                        <button class="link" @click="open('grant', a)">调整角色</button>
                        <button class="link" @click="open('reset', a)">重置密码</button>
                        <button class="link" @click="open('availability', a)">{{ a.enabled ? '停用账号' : '启用账号' }}</button>
                      </template>
                      <span v-else class="muted">当前账号</span>
                      <button class="link" @click="open('accountHistory', a)">操作记录</button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="table-foot ledger-footer">
            <span role="status">{{ accounts.length ? '共 ' + accounts.length + ' 个账号' : '没有匹配的账号' }}</span>
            <nav v-if="accountsPages > 1" class="ledger-pages" aria-label="账号分页">
              <button class="mini" :disabled="accountsPage <= 1" @click="accountsPage--">上一页</button>
              <span>第 {{ accountsPage }} / {{ accountsPages }} 页</span>
              <button class="mini" :disabled="accountsPage >= accountsPages" @click="accountsPage++">下一页</button>
            </nav>
          </div>
        </section>
      </main>
    </div>
    <Dialogs
      v-if="dialog"
      :key="dialog.kind + '-' + (dialog.item?.code || '')"
      :kind="dialog.kind"
      :item="dialog.item"
      :fixture-code="dialog.fixtureCode"
      :db="db"
      :refresh="refresh"
      @close="dialog = null"
      @notice="inform"
    />
    <div v-if="toast" class="toast" role="status"><Check :size="16" :stroke-width="1.5" />{{ toast }}</div>
  </div>
</template>
