<script setup>
import { computed, ref, watch } from 'vue'
import {
  ArrowUpRight,
  CalendarDays,
  Check,
  ChevronRight,
  CircleCheck,
  ClipboardList,
  KeyRound,
  Layers3,
  LayoutDashboard,
  LogOut,
  MapPin,
  Menu,
  Monitor,
  Plus,
  Search,
  UsersRound,
  Wrench,
  Activity,
  ScanLine,
} from 'lucide-vue-next'
import Dialogs from './Dialogs.vue'
import { roles, states, phases, nameOf, stamp } from './ui.js'
const props = defineProps({ db: Object, refresh: Function })
defineEmits(['logout', 'password'])
const page = ref('工作台'),
  navOpen = ref(false),
  query = ref(''),
  filter = ref(''),
  dialog = ref(null),
  toast = ref('')
let timer
function inform(msg) {
  toast.value = msg
  clearTimeout(timer)
  timer = setTimeout(() => (toast.value = ''), 3500)
}
const manager = computed(() => props.db.user.role === 'MANAGER'),
  admin = computed(() => props.db.user.role === 'ADMIN')
const nav = computed(() => [
  { name: '工作台', icon: LayoutDashboard },
  { name: '工单管理', icon: ClipboardList },
  { name: '夹具台账', icon: Layers3 },
  { name: '工位与型号', icon: MapPin },
  ...(admin.value ? [{ name: '账号管理', icon: UsersRound }] : []),
])
const hints = {
  工作台: '查看车间夹具状态，处理待分配工单。',
  工单管理: '按目标工位和型号匹配夹具，跟踪每张工单的分配进度。',
  夹具台账: '按实物编号查询位置、可用状态和流转履历。',
  工位与型号: '查看工位资料与夹具型号的适配范围。',
  账号管理: '登记使用人员，管理账号角色。',
}
const counts = computed(() =>
  Object.fromEntries(
    Object.keys(states).map((k) => [k, props.db.fixtures.filter((f) => f.state === k).length]),
  ),
)
const colors = { IDLE: '#238773', ALLOCATED: '#d39b31', BORROWED: '#4269d4', MAINTENANCE: '#bf6657' }
function share(key) {
  const total = props.db.fixtures.length
  return total ? Number(((100 * counts.value[key]) / total).toFixed(1)) : 0
}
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
    icon: Layers3,
    tone: 'neutral',
    target: '夹具台账',
    key: '',
  },
  {
    label: '空闲可用',
    value: counts.value.IDLE,
    unit: '件',
    icon: CircleCheck,
    tone: 'sage',
    target: '夹具台账',
    key: 'IDLE',
  },
  {
    label: '待分配工单',
    value: props.db.orders.filter((o) => o.status === 'PENDING').length,
    unit: '张',
    icon: ClipboardList,
    tone: 'gold',
    target: '工单管理',
    key: 'PENDING',
  },
  {
    label: '维护中',
    value: counts.value.MAINTENANCE,
    unit: '件',
    icon: Wrench,
    tone: 'clay',
    target: '夹具台账',
    key: 'MAINTENANCE',
  },
])
const today = new Intl.DateTimeFormat('zh-CN', { month: 'long', day: 'numeric', weekday: 'long' }).format(
  new Date(),
)
const matches = (...v) => v.join(' ').toLowerCase().includes(query.value.trim().toLowerCase())
const fixtures = computed(() =>
  props.db.fixtures.filter(
    (f) =>
      (!filter.value || filter.value === f.state) &&
      matches(f.code, f.model, nameOf(props.db.models, f.model), f.location),
  ),
)
const orders = computed(() =>
  props.db.orders.filter(
    (o) =>
      (!filter.value || filter.value === o.status) &&
      matches(o.code, o.station, nameOf(props.db.stations, o.station), nameOf(props.db.accounts, o.operator)),
  ),
)
function open(kind, item = null) {
  dialog.value = { kind, item }
}
function go(name, key = '') {
  page.value = name
  filter.value = key
  query.value = ''
  navOpen.value = false
}
function demand(code) {
  return props.db.lines
    .filter((l) => l.orderCode === code)
    .map((l) => l.model + ' 型 × ' + l.quantity)
    .join('、')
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
  <div class="shell">
    <button v-if="navOpen" class="scrim" aria-label="关闭菜单" @click="navOpen = false"></button>
    <aside id="work-nav" :class="['sidebar', { show: navOpen }]" @keydown.esc="navOpen = false">
      <div class="brand">
        <i class="brand-mark" aria-hidden="true"></i>
        <div><strong>工装台</strong><small>车间夹具管理</small></div>
      </div>
      <nav aria-label="主导航">
        <button
          v-for="n in nav"
          :key="n.name"
          :aria-current="page === n.name ? 'page' : undefined"
          :class="{ active: page === n.name }"
          @click="go(n.name)"
        >
          <component :is="n.icon" :size="19" />{{ n.name }}
        </button>
      </nav>
      <div class="sidebar-bottom">
        <button class="person" @click="open('profile')">
          <span class="avatar">{{ db.user.name.slice(0, 1) }}</span
          ><span
            ><strong>{{ db.user.name }}</strong
            ><small>{{ roles[db.user.role] }}</small></span
          ><ChevronRight :size="15" />
        </button>
        <div class="account-tools">
          <button class="switch" @click="$emit('password')"><KeyRound :size="15" />修改密码</button
          ><button class="switch" @click="$emit('logout')"><LogOut :size="15" />退出登录</button>
        </div>
      </div>
    </aside>
    <div class="main">
      <header class="bar">
        <div>
          <button
            class="mobile-toggle"
            @click="navOpen = true"
            aria-label="打开导航"
            aria-controls="work-nav"
            :aria-expanded="navOpen"
          >
            <Menu :size="22" /></button
          ><span>生产管理</span><ChevronRight :size="14" /><b>{{ page }}</b>
        </div>
        <span class="environment"><Monitor :size="15" />本地工作空间</span>
      </header>
      <main class="canvas">
        <div class="page-head">
          <div>
            <h1>{{ page === '工作台' ? '车间工作台' : page }}</h1>
            <p>{{ hints[page] }}</p>
          </div>
          <div class="head-tools">
            <span class="date" v-if="page === '工作台'"><CalendarDays :size="16" />{{ today }}</span>
            <button v-if="manager || (admin && page === '账号管理')" class="primary" @click="open(newKind)">
              <Plus :size="17" />{{ newLabel[newKind] }}
            </button>
          </div>
        </div>
        <template v-if="page === '工作台'">
          <div class="metrics">
            <button
              v-for="m in metrics"
              :class="['metric', m.tone]"
              @click="go(m.target, m.key)"
              :key="m.label"
            >
              <span class="metric-label"
                ><i><component :is="m.icon" :size="18" /></i>{{ m.label }}</span
              >
              <span class="metric-value"
                ><strong>{{ m.value }}</strong
                ><small>{{ m.unit }}</small
                ><ArrowUpRight :size="17" aria-hidden="true"
              /></span>
            </button>
          </div>
          <div class="board-grid">
            <section class="panel queue">
              <div class="panel-head">
                <h2><ClipboardList />工单队列</h2>
                <button class="link" @click="go('工单管理')">全部工单<ChevronRight :size="15" /></button>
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
                        <button class="code-link" @click="open('job', o)">{{ o.code }}</button>
                      </td>
                      <td>
                        <span class="station-code">{{ o.station }}</span
                        >{{ nameOf(db.stations, o.station) }}
                      </td>
                      <td>{{ demand(o.code) }}</td>
                      <td>
                        <span :class="['badge', o.status]">{{ phases[o.status] }}</span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <p v-if="!db.orders.length" class="empty">暂无工单</p>
            </section>
            <section class="panel">
              <div class="panel-head">
                <h2><ScanLine />夹具状态分布</h2>
              </div>
              <div class="distribution">
                <div class="status-meter" aria-hidden="true">
                  <i
                    v-for="(_, key) in states"
                    :key="key"
                    v-show="counts[key]"
                    :style="{ flex: counts[key], backgroundColor: colors[key] }"
                  ></i>
                </div>
                <div class="legend">
                  <button v-for="(label, key) in states" :key="key" @click="go('夹具台账', key)">
                    <i :style="{ background: colors[key] }"></i><span>{{ label }}</span
                    ><small>{{ share(key) }}%</small><b>{{ counts[key] }} 件</b>
                  </button>
                </div>
              </div>
            </section>
          </div>
          <section class="panel activity">
            <div class="panel-head">
              <h2><Activity />最近流转</h2>
              <span class="muted">最新 {{ Math.min(5, db.recent.length) }} 条</span>
            </div>
            <ul v-if="db.recent.length" class="activity-list">
              <li v-for="e in db.recent.slice(0, 5)" :key="e.id">
                <span
                  class="activity-marker"
                  :style="{ backgroundColor: colors[e.toState] }"
                  aria-hidden="true"
                ></span>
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
                ><time>{{ stamp(e.happened) }}</time>
              </li>
            </ul>
            <p v-else class="empty">暂无流转记录</p>
          </section>
        </template>
        <section v-if="page === '夹具台账' || page === '工单管理'" class="panel registry">
          <div class="toolbar">
            <div class="tabs" role="group" aria-label="筛选状态">
              <button
                v-for="(label, id) in { '': '全部', ...(page === '夹具台账' ? states : phases) }"
                :key="id"
                :aria-pressed="id === filter"
                @click="filter = id"
              >
                {{ label }}
              </button>
            </div>
            <div class="search">
              <Search :size="17" aria-hidden="true" /><input
                v-model="query"
                :placeholder="page === '夹具台账' ? '搜索夹具、型号或位置' : '搜索工单、工位或操作员'"
                aria-label="搜索"
              />
            </div>
          </div>
          <div class="table-scroll">
            <table v-if="page === '夹具台账'">
              <thead>
                <tr>
                  <th>实物编号</th>
                  <th>夹具型号</th>
                  <th>适配工位</th>
                  <th>当前位置</th>
                  <th>状态</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="f in fixtures" :key="f.code">
                  <td data-label="实物编号" class="mono">{{ f.code }}</td>
                  <td data-label="夹具型号">{{ f.model }} · {{ nameOf(db.models, f.model) }}</td>
                  <td data-label="适配工位">{{ fit(f.code, db.fits) }}</td>
                  <td data-label="当前位置">{{ f.location }}</td>
                  <td data-label="状态">
                    <span :class="['badge', f.state]">{{ states[f.state] }}</span>
                  </td>
                  <td data-label="操作">
                    <button class="link" @click="open('history', f)">查看详情</button>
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
                  <td data-label="工单编号" class="mono">{{ o.code }}</td>
                  <td data-label="目标工位">{{ o.station }} · {{ nameOf(db.stations, o.station) }}</td>
                  <td data-label="需求明细">{{ demand(o.code) }}</td>
                  <td data-label="操作员">{{ nameOf(db.accounts, o.operator) }}</td>
                  <td data-label="状态">
                    <span :class="['badge', o.status]">{{ phases[o.status] }}</span>
                  </td>
                  <td data-label="操作">
                    <button class="link" @click="open('job', o)">
                      {{ o.status === 'PENDING' && manager ? '匹配分配' : '查看详情' }}
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="table-foot">
            {{
              (page === '夹具台账' ? fixtures : orders).length
                ? '共 ' + (page === '夹具台账' ? fixtures : orders).length + ' 条记录'
                : '没有匹配的记录'
            }}
          </div>
        </section>
        <div v-if="page === '工位与型号'" class="catalog">
          <section class="panel">
            <div class="panel-head">
              <h2><MapPin />工位资料</h2>
            </div>
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>编号</th>
                    <th>工位名称</th>
                    <th v-if="manager">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="s in db.stations" :key="s.code">
                    <td class="mono">{{ s.code }}</td>
                    <td>{{ s.name }}</td>
                    <td v-if="manager"><button class="link" @click="open('editStation', s)">编辑</button></td>
                  </tr>
                </tbody>
              </table>
            </div>
          </section>
          <section class="panel">
            <div class="panel-head">
              <h2><Layers3 />夹具型号</h2>
              <button v-if="manager" class="link" @click="open('model')"><Plus :size="14" />新增型号</button>
            </div>
            <div class="table-scroll">
              <table>
                <thead>
                  <tr>
                    <th>型号</th>
                    <th>名称</th>
                    <th>适配工位</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="m in db.models" :key="m.code">
                    <td class="mono">{{ m.code }}</td>
                    <td>{{ m.name }}</td>
                    <td>{{ fit(m.code, db.modelFits) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </section>
        </div>
        <section v-if="page === '账号管理'" class="panel">
          <div class="panel-head">
            <h2><UsersRound />使用人员</h2>
          </div>
          <div class="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>账号</th>
                  <th>姓名</th>
                  <th>角色</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="a in db.accounts" :key="a.code">
                  <td class="mono">{{ a.code }}</td>
                  <td>{{ a.name }}</td>
                  <td>{{ roles[a.role] }}</td>
                  <td>
                    <div v-if="db.user.code !== a.code" class="account-actions">
                      <button class="link" @click="open('grant', a)">调整角色</button>
                      <button class="link" @click="open('reset', a)">重置密码</button>
                    </div>
                    <span v-else class="muted">当前账号</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </main>
    </div>
    <Dialogs
      v-if="dialog"
      :key="dialog.kind + '-' + (dialog.item?.code || '')"
      :kind="dialog.kind"
      :item="dialog.item"
      :db="db"
      :refresh="refresh"
      @close="dialog = null"
      @notice="inform"
    />
    <div v-if="toast" class="toast" role="status"><Check :size="16" />{{ toast }}</div>
  </div>
</template>
