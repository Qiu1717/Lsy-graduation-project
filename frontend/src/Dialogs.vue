<script setup>
import { ref, computed, nextTick, onMounted, watch } from 'vue'
import { X, Plus, Trash2, Wrench } from 'lucide-vue-next'
import EventTimeline from './EventTimeline.vue'
import MatchAnalysis from './MatchAnalysis.vue'
import { api, states, phases, roles, nameOf, duration, stamp, accountActions } from './ui.js'
const p = defineProps({ kind: String, item: Object, fixtureCode: String, db: Object, refresh: Function })
const emit = defineEmits(['close', 'notice'])
const operators = computed(() => p.db.accounts.filter((a) => a.enabled && a.role === 'OPERATOR'))
const activeStations = computed(() => p.db.stations.filter((s) => s.enabled))
const box = ref(null),
  title = ref(null),
  error = ref(''),
  loading = ref(false),
  saving = ref(false),
  plan = ref(null),
  jobView = ref('detail'),
  history = ref(null),
  accountHistory = ref(null),
  accountHistoryLoading = ref(false),
  jobEvents = ref(null),
  chosen = ref([]),
  locationInput = ref(null),
  locationEdit = ref(null),
  notes = ref(Object.create(null)),
  returns = ref(Object.create(null)),
  historyGroup = ref('动态')
const form = ref({
  code: '',
  name: p.kind === 'profile' ? p.db.user.name : p.item?.name || '',
  enabled: p.item?.enabled ?? true,
  role: p.item?.role || 'OPERATOR',
  password: '',
  currentPassword: '',
  location: '工装库',
  model: p.db.models[0]?.code || '',
  stations: p.kind === 'editModel' ? p.db.modelFits.filter((f) => f.owner === p.item.code).map((f) => f.station) : [],
  station: activeStations.value[0]?.code || '',
  operator: operators.value[0]?.code || '',
  lines: [{ model: p.db.models[0]?.code || '', quantity: 1 }],
})
const titles = {
  order: '登记工单',
  fixture: '登记夹具',
  station: '新增工位',
  editStation: '编辑工位',
  model: '新增型号',
  editModel: '编辑型号',
  profile: '个人资料',
  account: '新增账号',
  editAccount: '编辑账号资料',
  accountHistory: '账号操作记录',
  grant: '调整角色',
  reset: '重置临时口令',
  availability: p.item?.enabled ? '停用账号' : '启用账号',
  history: '夹具详情',
  job: '工单详情',
}
const managers = computed(() => p.db.user.role === 'MANAGER')
const affectedOrders = computed(() => p.db.orders.filter(o => o.station === p.item?.code && o.status === 'PENDING'))
const job = computed(() => plan.value?.job || p.db.orders.find((i) => i.code === p.item?.code))
const fixture = computed(() => p.db.fixtures.find((i) => i.code === p.item?.code))
const fixtureJob = computed(() => p.db.orders.find((o) => o.code === fixture.value?.orderCode))
const borrower = computed(() => history.value?.allocations.find(
  (a) => a.status === 'ACTIVE' && a.assigned.orderCode === fixture.value?.orderCode,
)?.borrowed?.actor)
const historyGroups = computed(() => history.value?.usage ? ['动态', '分配', '维修', '时长'] : ['动态', '分配'])
const lines = computed(() => plan.value?.lines || p.db.lines.filter((l) => l.orderCode === job.value?.code))
const rows = computed(() => plan.value?.matches || [])
const revision = computed(() => plan.value?.changes[0]?.id || 0)
const editing = computed(() => p.kind === 'job' && jobView.value === 'edit')
const missingBasis = computed(() => {
  if (['model', 'editModel'].includes(p.kind) && !p.db.stations.length) return '请先新增工位，再设置型号的适配范围。'
  if (p.kind === 'fixture' && !p.db.models.length) return '请先在「工位与型号」新增型号，再登记夹具。'
  if (p.kind === 'order' || editing.value) {
    const missing = []
    if (!activeStations.value.length) missing.push('已启用工位')
    if (!p.db.models.length) missing.push('夹具型号')
    if (!operators.value.length) missing.push('已启用操作员')
    if (missing.length) return '登记工单需要' + missing.join('、') + '。请先补齐这些资料。'
  }
  return ''
})
const pendingManager = computed(() => managers.value && plan.value?.job.status === 'PENDING')
const operatorAvailable = computed(() => operators.value.some((a) => a.code === job.value?.operator))
const stationAvailable = computed(() => activeStations.value.some((s) => s.code === job.value?.station))
const occupied = computed(() => p.db.fixtures
  .filter((f) => f.orderCode === job.value?.code && f.orderCode)
  .sort((a, b) => Number(b.code === p.fixtureCode) - Number(a.code === p.fixtureCode)))
const canCancel = computed(
  () =>
    occupied.value.length > 0 &&
    occupied.value.every((f) => f.state === 'ALLOCATED') &&
    occupied.value.length === lines.value.reduce((n, l) => n + l.quantity, 0),
)
const ownJob = computed(() => p.db.user.role === 'OPERATOR' && job.value?.operator === p.db.user.code)
const allowed = computed(() =>
  ['model', 'editModel'].includes(p.kind)
    ? p.db.stations
    : p.db.stations.filter((s) =>
        p.db.modelFits.some((f) => f.owner === form.value.model && f.station === s.code),
      ),
)
const complete = computed(
  () =>
    rows.value.length &&
    rows.value.every((r) => r.candidates.filter((f) => chosen.value.includes(f.code)).length === r.quantity),
)
const usageFields = [
  ['累计闲置', 'idleSeconds'],
  ['累计待领', 'allocatedSeconds'],
  ['累计借出', 'borrowedSeconds'],
  ['累计维修', 'maintenanceSeconds'],
]
const allocationStates = {
  ACTIVE: { label: '当前占用', style: 'ACTIVE' },
  REVOKED: { label: '已撤销', style: 'CANCELLED' },
  RETURNED: { label: '已归还', style: 'DONE' },
}
const accountHistoryPages = computed(() => Math.ceil((accountHistory.value?.total || 0) / (accountHistory.value?.size || 10)))
watch(
  () => form.value.model,
  () => (form.value.stations = []),
)
async function details() {
  if (p.kind === 'history') history.value = await api('/fixtures/' + p.item.code + '/history')
  if (p.kind === 'accountHistory') await loadAccountHistory(1)
  if (p.kind === 'job') {
    const path = '/orders/' + p.item.code
    const [events, currentPlan] = await Promise.all([
      api(path + '/history'),
      p.db.user.role === 'OPERATOR' ? null : api(path + '/plan'),
    ])
    jobEvents.value = events
    plan.value = currentPlan
    chosen.value = []
  }
}
async function loadAccountHistory(page) {
  if (accountHistoryLoading.value) return
  accountHistoryLoading.value = true
  error.value = ''
  try {
    accountHistory.value = await api('/accounts/' + p.item.code + '/history?page=' + page)
  } catch (e) {
    error.value = e.message
  } finally {
    accountHistoryLoading.value = false
  }
}
async function reload() {
  loading.value = true
  try {
    if (['order', 'job', 'history'].includes(p.kind)) {
      await p.refresh()
      if (p.kind === 'order') {
        form.value.operator = operators.value[0]?.code || ''
        form.value.station = activeStations.value[0]?.code || ''
      }
    }
    await details()
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(async () => {
  box.value.showModal()
  title.value.focus()
  await reload()
  if (p.fixtureCode && ownJob.value && !error.value) {
    await nextTick()
    const target = box.value?.querySelector('.priority-fixture')
    if (target) target.focus()
    else error.value = p.fixtureCode + ' 已不在本工单的占用清单中，请核对最新状态。'
  }
})
function dismiss() {
  box.value?.close()
  emit('close')
}
function close() {
  if (!saving.value) dismiss()
}
async function showJob(view, clearError = true) {
  if (clearError) error.value = ''
  if (view === 'edit') {
    form.value.station = stationAvailable.value ? job.value.station : ''
    form.value.operator = operatorAvailable.value ? job.value.operator : ''
    form.value.lines = lines.value.map(({ model, quantity }) => ({ model, quantity }))
  }
  jobView.value = view
  await nextTick()
  title.value?.focus()
}
async function submit(path, body, message, stay = false) {
  if (saving.value) return
  saving.value = true
  error.value = ''
  let saved = false
  try {
    await api(path, body)
    saved = true
    await p.refresh()
    if (stay) {
      await details()
      if (p.kind === 'job') await showJob('detail')
    } else dismiss()
    emit('notice', message)
    return true
  } catch (e) {
    if (saved) {
      dismiss()
      emit('notice', message + '，但数据刷新失败，请刷新核对，勿重复提交。', true)
      return
    }
    error.value = e.message
    if (e.status === 409) {
      try {
        await p.refresh()
        await details()
        if (p.kind === 'job') await showJob('detail', false)
        if (locationEdit.value) locationEdit.value.previousLocation = fixture.value.location
      } catch (refreshError) {
        error.value = refreshError.message
      }
    }
  } finally {
    saving.value = false
  }
}
function save() {
  if (p.kind === 'availability') {
    const enabled = !p.item.enabled
    submit('/accounts/' + p.item.code + '/availability', { enabled, currentPassword: form.value.currentPassword },
      enabled ? '账号已启用' : '账号已停用')
    return
  }
  if (editing.value) {
    const { station, operator, lines } = form.value
    submit('/orders/' + job.value.code + '/edit', { station, operator, lines, revision: revision.value },
      '工单已更新', true)
    return
  }
  const target = {
    order: '/orders',
    fixture: '/fixtures',
    station: '/stations',
    editStation: '/stations/' + p.item?.code,
    model: '/models',
    editModel: '/models/' + p.item?.code,
    profile: '/profile',
    account: '/accounts',
    editAccount: '/accounts/' + p.item?.code + '/profile',
    grant: '/accounts/' + p.item?.code + '/role',
    reset: '/accounts/' + p.item?.code + '/password',
  }[p.kind]
  submit(target, form.value, '已保存')
}
async function editLocation() {
  error.value = ''
  locationEdit.value = { previousLocation: fixture.value.location, location: fixture.value.location }
  await nextTick()
  locationInput.value?.focus()
}
async function saveLocation() {
  const saved = await submit('/fixtures/' + fixture.value.code + '/location', locationEdit.value, '夹具位置已更新', true)
  if (saved) {
    locationEdit.value = null
    title.value.focus()
  }
}
async function act(f, action) {
  const saved = await submit(
    '/fixtures/' + f.code + '/actions',
    { action, orderCode: f.orderCode, note: notes.value[f.code] || '' },
    f.code + ' 状态已更新',
    true,
  )
  if (saved) {
    delete notes.value[f.code]
    delete returns.value[f.code]
  }
}
function fit(code) {
  return p.db.fits
    .filter((f) => f.owner === code)
    .map((f) => f.station)
    .join(' / ')
}
</script>
<template>
  <dialog
    ref="box"
    aria-labelledby="dialog-title"
    class="dialog"
    :class="{ 'fixture-drawer': kind === 'history' }"
    @cancel.prevent="close"
    @click="
      (e) => {
        if (e.target === box) close()
      }
    "
  >
    <article>
      <header class="dialog-head">
        <h2 id="dialog-title" ref="title" tabindex="-1">
          {{ editing ? '修改工单' : jobView === 'void' ? '取消工单' : titles[kind] }}
          <span v-if="item && ['job', 'history', 'editAccount', 'accountHistory'].includes(kind)" class="mono">{{ item.code }}</span>
        </h2>
        <button class="icon-btn" aria-label="关闭" :disabled="saving" @click="close">
          <X :size="18" :stroke-width="1.5" aria-hidden="true" />
        </button>
      </header>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-if="loading" class="empty" role="status">正在读取数据…</p>
      <template v-else-if="kind === 'job' && job && !editing">
        <dl class="facts">
          <div>
            <dt>目标工位</dt>
            <dd>{{ job.station }} · {{ nameOf(db.stations, job.station) }}</dd>
          </div>
          <div>
            <dt>操作员</dt>
            <dd>{{ nameOf(db.accounts, job.operator) }}</dd>
          </div>
          <div>
            <dt>工单状态</dt>
            <dd><span :class="['badge', job.status]">{{ phases[job.status] }}</span></dd>
          </div>
        </dl>
        <h3>需求明细</h3>
        <div class="chips">
          <span v-for="l in lines" :key="l.model">
            {{ l.model }} 型 · {{ nameOf(db.models, l.model) }} × <b class="quantity">{{ l.quantity }}</b>
          </span>
        </div>
        <template v-if="pendingManager && jobView === 'void'">
          <p class="help">确认取消这张工单？取消后将停止匹配，工单和已有记录仍可查询。</p>
          <footer>
            <button class="secondary" :disabled="saving" @click="showJob('detail')">返回详情</button>
            <button class="primary" :disabled="saving"
              @click="submit('/orders/' + job.code + '/void', { revision }, '工单已取消', true)"
            >确认取消工单</button>
          </footer>
        </template>
        <template v-else-if="pendingManager">
          <div class="job-edit-actions">
            <button class="mini" :disabled="saving" @click="showJob('edit')">修改工单</button>
            <button class="mini" :disabled="saving" @click="showJob('void')">取消工单</button>
          </div>
          <h3>匹配分析</h3>
          <p v-if="operatorAvailable && stationAvailable" class="help">优先推荐连续闲置较久的夹具。请按需求勾选，整单确认。</p>
          <p v-if="!operatorAvailable" class="help warning">原操作员已停用或变更角色，请点“修改工单”重新指定操作员。</p>
          <p v-if="!stationAvailable" class="help warning">目标工位已停用，请点“修改工单”选择启用的工位。</p>
          <MatchAnalysis v-model="chosen" :plan="plan" :station-available="stationAvailable"
            :disabled="saving || !operatorAvailable || !stationAvailable" />
          <footer>
            <button class="secondary" @click="close">关闭</button
            ><button
              class="primary"
              :disabled="saving || !complete || !operatorAvailable || !stationAvailable"
              @click="submit('/orders/' + job.code + '/assign', { fixtures: chosen, revision }, '整单分配成功', true)"
            >
              确认分配
            </button>
          </footer>
        </template>
        <template v-if="occupied.length"
          ><h3>已占用实物</h3>
          <div v-for="f in occupied" :key="f.code" class="action-row"
            :class="{ 'fixture-action': ownJob, 'priority-fixture': f.code === fixtureCode }"
            role="group" :aria-label="f.code" tabindex="-1">
            <span
              ><b class="mono">{{ f.code }}</b>
              <em :class="['badge', f.state]">{{ states[f.state] }}</em>
              <span class="muted">{{ nameOf(db.models, f.model) }}</span>
            </span>
            <template v-if="ownJob">
              <p v-if="f.state === 'ALLOCATED'">{{ f.location }} → 工位 {{ job.station }}</p>
              <fieldset v-else-if="f.state === 'BORROWED'" :disabled="saving">
                <legend>归还去向</legend>
                <label><input type="radio" :name="'return-' + f.code" v-model="returns[f.code]" value="return" />完好归还 → 工装库</label>
                <label><input type="radio" :name="'return-' + f.code" v-model="returns[f.code]" value="damaged" />损坏送修 → 维修区</label>
              </fieldset>
              <div class="action-controls">
                <label>办理备注（选填）
                  <input v-model="notes[f.code]" :disabled="saving" maxlength="160"
                    :placeholder="f.state === 'ALLOCATED' ? '填写领用用途' : '填写归还情况'" />
                </label>
                <button v-if="f.state === 'ALLOCATED'" class="primary" :disabled="saving" @click="act(f, 'borrow')">
                  确认领用
                </button>
                <button v-else-if="f.state === 'BORROWED'" class="primary" :disabled="saving || !returns[f.code]"
                  @click="act(f, returns[f.code])">
                  {{ returns[f.code] === 'damaged' ? '确认送修' : '确认归还' }}
                </button>
              </div>
            </template>
          </div>
          <footer v-if="managers && canCancel">
            <button
              class="secondary"
              :disabled="saving"
              @click="submit('/orders/' + job.code + '/cancel', { revision }, '已撤销整单分配', true)"
            >
              撤销分配
            </button>
          </footer>
        </template>
        <section v-if="plan?.changes.length && jobView === 'detail'" aria-label="工单变更记录">
          <h3>工单变更记录</h3>
          <ol class="timeline">
            <li v-for="change in plan.changes" :key="change.id">
              <div><b>{{ change.actionName }}</b><time :datetime="change.happened">{{ stamp(change.happened) }}</time></div>
              <small>{{ nameOf(db.accounts, change.actor) }}</small>
            </li>
          </ol>
        </section>
        <section v-if="jobEvents && jobView === 'detail'" aria-label="工单流转记录">
          <h3>工单流转记录</h3>
          <EventTimeline v-if="jobEvents.length" :events="jobEvents" :accounts="db.accounts" by-order />
          <p v-else class="help">暂无流转记录。</p>
        </section>
      </template>
      <template v-else-if="kind === 'history' && fixture">
        <dl class="facts" :class="{ 'fixture-summary': !fixtureJob }">
          <div>
            <dt>型号</dt>
            <dd>{{ fixture.model }} · {{ nameOf(db.models, fixture.model) }}</dd>
          </div>
          <div>
            <dt>当前位置</dt>
            <dd>{{ fixture.location }}</dd>
          </div>
          <div>
            <dt>当前状态</dt>
            <dd><span :class="['badge', fixture.state]">{{ states[fixture.state] }}</span></dd>
          </div>
          <div>
            <dt>适配工位</dt>
            <dd>{{ fit(fixture.code) || '暂无' }}</dd>
          </div>
          <template v-if="fixtureJob">
            <div>
              <dt>目标工位</dt>
              <dd>{{ fixtureJob.station }} · {{ nameOf(db.stations, fixtureJob.station) }}</dd>
            </div>
            <div>
              <dt>{{ borrower ? '当前领用人' : '负责操作员' }}</dt>
              <dd>{{ nameOf(db.accounts, borrower || fixtureJob.operator) }}</dd>
            </div>
          </template>
        </dl>
        <p v-if="fixture.orderCode" class="detail-meta">关联工单 <b class="mono">{{ fixture.orderCode }}</b></p>
        <div v-if="managers && fixture.state !== 'BORROWED'" class="job-edit-actions">
          <form v-if="locationEdit" class="edit-form location-edit" @submit.prevent="saveLocation">
            <label>存放位置
              <input ref="locationInput" v-model.trim="locationEdit.location" :disabled="saving" required maxlength="80" />
            </label>
            <div class="job-edit-actions">
              <button type="button" class="mini" :disabled="saving" @click="locationEdit = null">取消修改</button>
              <button class="mini" :disabled="saving">保存位置</button>
            </div>
          </form>
          <button v-else class="mini" :disabled="saving" @click="editLocation">修改位置</button>
        </div>
        <div v-if="managers && ['IDLE', 'MAINTENANCE'].includes(fixture.state)" class="maintenance">
          <label
            >维护备注（选填）<input
              v-model="notes[fixture.code]"
              :disabled="saving"
              maxlength="160"
              placeholder="填写送修原因或维修结果" /></label
          ><button
            class="secondary"
            :disabled="saving"
            @click="act(fixture, fixture.state === 'IDLE' ? 'service' : 'repair')"
          >
            <Wrench :size="16" :stroke-width="1.5" />{{ fixture.state === 'IDLE' ? '登记送修' : '维修完成' }}
          </button>
        </div>
        <div v-if="history" class="tabs history-groups" role="group" aria-label="夹具档案">
          <button v-for="group in historyGroups" :key="group" :aria-pressed="historyGroup === group"
            @click="historyGroup = group">{{ group }}</button>
        </div>
        <section v-if="historyGroup === '时长' && history?.usage" aria-label="累计时长">
          <h3>累计时长</h3>
          <dl class="facts usage-facts">
            <div v-for="[label, key] in usageFields" :key="key">
              <dt>{{ label }}</dt>
              <dd class="mono">{{ duration(history.usage[key]) }}</dd>
            </div>
          </dl>
          <p class="detail-meta">
            <span v-if="history.usage.currentIdleSeconds != null">
              当前连续闲置 {{ duration(history.usage.currentIdleSeconds) }} ·
            </span>
            截至 <time :datetime="history.usage.measuredAt">{{ stamp(history.usage.measuredAt) }}</time>
          </p>
        </section>
        <section v-if="historyGroup === '分配' && history" aria-label="分配记录">
          <h3>分配记录</h3>
          <p v-if="!history.allocations.length" class="help">暂无相关分配记录。</p>
          <article v-for="round in history.allocations" :key="round.assigned.id" class="history-period">
            <header>
              <b class="mono">{{ round.assigned.orderCode }}</b>
              <span :class="['badge', allocationStates[round.status].style]">{{ allocationStates[round.status].label }}</span>
            </header>
            <p>
              分配 · <time :datetime="round.assigned.happened">{{ stamp(round.assigned.happened) }}</time>
              · {{ nameOf(db.accounts, round.assigned.actor) }}
            </p>
            <p v-if="round.borrowed">
              领用 · <time :datetime="round.borrowed.happened">{{ stamp(round.borrowed.happened) }}</time>
              · {{ nameOf(db.accounts, round.borrowed.actor) }}
            </p>
            <p v-if="round.ended">
              {{ round.ended.actionName }} · <time :datetime="round.ended.happened">{{ stamp(round.ended.happened) }}</time>
              · {{ nameOf(db.accounts, round.ended.actor) }}
            </p>
          </article>
        </section>
        <section v-if="historyGroup === '维修' && history" aria-label="维修区间">
          <h3>维修区间</h3>
          <p v-if="!history.maintenance.length" class="help">暂无维修记录。</p>
          <article v-for="m in history.maintenance" :key="m.started.id" class="history-period">
            <header>
              <b>{{ m.finished ? '已修复' : '维修中' }}</b>
              <span>{{ m.finished ? '用时' : '已持续' }} {{ duration(m.seconds) }}</span>
            </header>
            <p v-if="m.started.orderCode">关联工单 <span class="mono">{{ m.started.orderCode }}</span></p>
            <p>送修 · {{ nameOf(db.accounts, m.started.actor) }} · {{ stamp(m.started.happened) }}</p>
            <p v-if="m.started.note">送修说明：{{ m.started.note }}</p>
            <template v-if="m.finished">
              <p>修复 · {{ nameOf(db.accounts, m.finished.actor) }} · {{ stamp(m.finished.happened) }}</p>
              <p v-if="m.finished.note">维修结果：{{ m.finished.note }}</p>
            </template>
          </article>
        </section>
        <section v-if="historyGroup === '动态' && history" aria-label="流转履历">
          <h3>{{ db.user.role === 'OPERATOR' ? '本人工单履历' : '流转履历' }}</h3>
          <EventTimeline v-if="history.events.length" :events="history.events" :accounts="db.accounts" />
          <p v-else class="help">暂无相关流转记录。</p>
        </section>
        <section v-if="historyGroup === '动态' && history?.locations.length" aria-label="位置变更记录">
          <h3>位置变更记录</h3>
          <ol class="timeline">
            <li v-for="entry in history.locations" :key="entry.id">
              <div><b>{{ entry.previousLocation }} → {{ entry.location }}</b><time :datetime="entry.happened">{{ stamp(entry.happened) }}</time></div>
              <small>{{ nameOf(db.accounts, entry.actor) }}</small>
            </li>
          </ol>
        </section>
        <template v-if="historyGroup === '时长' && history?.idle.length">
          <h3>闲置区间</h3>
          <div class="idle-row" v-for="i in history.idle" :key="i.start">
            <span>{{ stamp(i.start) }} 至 {{ i.end ? stamp(i.end) : '现在' }}</span
            ><b>{{ duration(i.seconds) }}</b>
          </div>
        </template>
      </template>
      <template v-else-if="kind === 'accountHistory'">
        <p class="detail-meta">{{ item.name }}</p>
        <ol v-if="accountHistory?.rows.length" class="timeline account-history" :aria-busy="accountHistoryLoading">
          <li v-for="entry in accountHistory.rows" :key="entry.id">
            <div>
              <b>{{ accountActions[entry.actionName] }}</b>
              <time :datetime="entry.happened">{{ stamp(entry.happened) }}</time>
            </div>
            <small>经手账号 {{ entry.actor }}</small>
            <p v-if="entry.actionName === 'CREATED'">初始角色 {{ roles[entry.nextValue] }}</p>
            <p v-if="entry.actionName === 'NAME_CHANGED'">{{ entry.previousValue }} → {{ entry.nextValue }}</p>
            <p v-if="entry.actionName === 'ROLE_CHANGED'">{{ roles[entry.previousValue] }} → {{ roles[entry.nextValue] }}</p>
          </li>
        </ol>
        <p v-else-if="accountHistory" class="help">暂无操作记录。</p>
        <footer v-if="accountHistoryPages > 1">
          <nav class="ledger-pages" aria-label="账号记录分页">
            <button class="mini" :disabled="accountHistoryLoading || accountHistory.page <= 1" @click="loadAccountHistory(accountHistory.page - 1)">上一页</button>
            <span role="status">第 {{ accountHistory.page }} / {{ accountHistoryPages }} 页</span>
            <button class="mini" :disabled="accountHistoryLoading || accountHistory.page >= accountHistoryPages" @click="loadAccountHistory(accountHistory.page + 1)">下一页</button>
          </nav>
        </footer>
      </template>
      <form v-else-if="editing || !['job', 'history'].includes(kind)" @submit.prevent="save" class="edit-form">
        <p v-if="missingBasis" class="help warning">{{ missingBasis }}</p>
        <label v-if="['order', 'fixture', 'station', 'model', 'account'].includes(kind)"
          >{{ kind === 'account' ? '登录账号' : '编号'
          }}<input
            v-model.trim="form.code"
            required
            pattern="[A-Za-z0-9_\-]{1,40}"
            maxlength="40"
            placeholder="使用字母、数字、横线或下划线"
        /></label>
        <label v-if="['station', 'editStation', 'model', 'editModel', 'account', 'editAccount', 'profile'].includes(kind)"
          >{{ ['profile', 'account', 'editAccount'].includes(kind) ? '姓名' : '名称'
          }}<input v-model.trim="form.name" required maxlength="80"
        /></label>
        <label v-if="kind === 'editStation'">工位状态
          <select v-model="form.enabled">
            <option :value="true">已启用</option>
            <option :value="false">已停用</option>
          </select>
        </label>
        <p v-if="kind === 'editStation' && !form.enabled" class="help">
          <span v-if="affectedOrders.length" class="warning">
            {{ affectedOrders.length }} 张待分配工单需改选工位或等待恢复（{{ affectedOrders.slice(0, 4).map(o => o.code).join('、') }}{{ affectedOrders.length > 4 ? '等' : '' }}）。
          </span>
          已分配工单可继续领用和归还。
        </p>
        <p v-if="kind === 'reset'" class="help">
          为 {{ item.name }}（{{ item.code }}）设置新临时口令。此账号将退出所有会话，下次登录需要改密。
        </p>
        <p v-if="kind === 'availability'" class="help">
          {{ item.name }}（{{ item.code }}）{{ item.enabled ? '停用后将退出已有会话，历史业务记录可继续查询。' : '启用后可以使用现有密码重新登录。' }}
        </p>
        <label v-if="['account', 'editAccount', 'grant', 'reset', 'availability'].includes(kind)"
          >您的管理员密码
          <input v-model="form.currentPassword" type="password" required autocomplete="current-password" />
        </label>
        <template v-if="kind === 'grant' || kind === 'account' || kind === 'reset'"
          ><label v-if="kind !== 'reset'"
            >角色<select v-model="form.role" aria-label="角色">
              <option v-for="(v, k) in roles" :value="k">{{ v }}</option>
            </select></label
          >
          <label v-if="kind !== 'grant'"
            >临时口令（至少 15 个字符）<input
              type="password"
              v-model="form.password"
              required
              minlength="15"
              maxlength="72"
              autocomplete="new-password" /></label
        ></template>
        <template v-if="kind === 'fixture'"
          ><label
            >夹具型号<select v-model="form.model" required>
              <option v-for="m in db.models" :value="m.code">{{ m.code }} · {{ m.name }}</option>
            </select></label
          ><label>当前位置<input v-model.trim="form.location" required maxlength="80" /></label
        ></template>
        <fieldset v-if="['fixture', 'model', 'editModel'].includes(kind)">
          <legend>适配工位</legend>
          <label v-for="s in allowed" :key="s.code" class="checkrow"
            ><input type="checkbox" :value="s.code" v-model="form.stations" />{{ s.code }} ·
            {{ s.name }}{{ s.enabled ? '' : '（已停用）' }}</label
          >
        </fieldset>
        <template v-if="kind === 'order' || editing"
          ><div class="two-inputs">
            <label
              >目标工位<select v-model="form.station" required>
                <option disabled value="">请选择启用的工位</option>
                <option v-for="s in activeStations" :key="s.code" :value="s.code">{{ s.code }} · {{ s.name }}</option>
              </select></label
            ><label
              >负责操作员<select v-model="form.operator" required>
                <option disabled value="">请选择操作员</option>
                <option v-for="a in operators" :key="a.code" :value="a.code">
                  {{ a.name }} · {{ a.code }}
                </option>
              </select></label
            >
          </div>
          <h3>需求明细</h3>
          <div v-for="(l, i) in form.lines" :key="i" class="line-edit">
            <label
              >型号<select v-model="l.model" aria-label="型号" required>
                <option v-for="m in db.models" :value="m.code">{{ m.code }} · {{ m.name }}</option>
              </select></label
            ><label>件数<input type="number" min="1" max="999" v-model.number="l.quantity" required /></label
            ><button
              type="button"
              class="icon-btn"
              :disabled="form.lines.length === 1"
              aria-label="移除明细"
              @click="form.lines.splice(i, 1)"
            >
              <Trash2 :size="16" :stroke-width="1.5" />
            </button>
          </div>
          <button
            type="button"
            class="link"
            :disabled="form.lines.length >= db.models.length"
            @click="
              form.lines.push({
                model: db.models.find((m) => !form.lines.some((l) => l.model === m.code))?.code,
                quantity: 1,
              })
            "
          >
            <Plus :size="16" :stroke-width="1.5" />添加需求型号
          </button></template
        >
        <footer>
          <button class="secondary" type="button" :disabled="saving" @click="editing ? showJob('detail') : close()">{{ editing ? '返回详情' : '取消' }}</button
          ><button
            class="primary"
            :disabled="saving || !!missingBasis || (['model', 'editModel', 'fixture'].includes(kind) && !form.stations.length)"
          >
            {{ saving ? '保存中…' : kind === 'availability' ? (item.enabled ? '确认停用' : '确认启用') : '保存' }}
          </button>
        </footer>
      </form>
    </article>
  </dialog>
</template>
<style scoped>
.dialog.fixture-drawer {
  width: min(608px, 100vw);
  max-width: 100vw;
  height: 100dvh;
  max-height: 100dvh;
  margin: 0 0 0 auto;
  border: 0;
  border-radius: 0;
  overscroll-behavior: contain;
  scroll-padding-top: 88px;
  overflow-wrap: anywhere;
}
.fixture-drawer > article {
  min-height: 100%;
  padding-top: 0;
}
.fixture-drawer .dialog-head {
  position: sticky;
  top: 0;
  z-index: 1;
  padding-top: 16px;
  background: var(--paper);
}
.fixture-summary {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.history-groups {
  margin-top: 24px;
}
.history-groups button {
  flex: 1;
}
.fixture-action {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: var(--panel-radius);
  margin-top: 12px;
  overflow-wrap: anywhere;
}
.fixture-action:focus,
.fixture-action:focus-within {
  outline: none;
  border-color: var(--focus);
}
.fixture-action > span,
.fixture-action fieldset {
  flex-wrap: wrap;
}
.fixture-action p {
  color: var(--muted);
}
.fixture-action fieldset,
.fixture-action fieldset label {
  display: flex;
  align-items: center;
  gap: 4px 16px;
}
.fixture-action fieldset {
  padding: 0;
  margin: 4px 0;
  border: 0;
}
.fixture-action fieldset label {
  min-height: 40px;
  gap: 8px;
  cursor: pointer;
}
.fixture-action input[type='radio'] {
  width: 16px;
  height: 16px;
  min-height: 0;
  margin: 0;
  padding: 0;
  accent-color: var(--accent);
}
.fixture-action .action-controls {
  align-items: end;
}
.action-controls label {
  flex: 1;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
@media (max-width: 520px) {
  .fixture-drawer .facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .fixture-action {
    padding: 12px;
  }
  .fixture-action .action-controls {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
  }
  .fixture-action fieldset label {
    min-height: 44px;
  }
}
</style>
