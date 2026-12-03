<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { X, Plus, Trash2, Wrench } from 'lucide-vue-next'
import { api, states, phases, roles, nameOf, duration, stamp } from './ui.js'
const p = defineProps({ kind: String, item: Object, db: Object, refresh: Function })
const emit = defineEmits(['close', 'notice'])
const box = ref(null),
  error = ref(''),
  loading = ref(false),
  saving = ref(false),
  rows = ref([]),
  history = ref(null),
  chosen = ref([]),
  note = ref('')
const form = ref({
  code: '',
  name: p.kind === 'profile' ? p.db.user.name : p.item?.name || '',
  role: p.item?.role || 'OPERATOR',
  password: '',
  currentPassword: '',
  location: '工装库',
  model: p.db.models[0]?.code || '',
  stations: [],
  station: p.db.stations[0]?.code || '',
  operator: p.db.accounts.find((a) => a.role === 'OPERATOR')?.code || '',
  lines: [{ model: p.db.models[0]?.code || '', quantity: 1 }],
})
const titles = {
  order: '登记工单',
  fixture: '登记夹具',
  station: '新增工位',
  editStation: '编辑工位',
  model: '新增型号',
  profile: '个人资料',
  account: '新增账号',
  grant: '调整角色',
  reset: '重置临时口令',
  history: '夹具详情',
  job: '工单详情',
}
const managers = computed(() => p.db.user.role === 'MANAGER')
const job = computed(() => p.db.orders.find((i) => i.code === p.item?.code))
const fixture = computed(() => p.db.fixtures.find((i) => i.code === p.item?.code))
const lines = computed(() => p.db.lines.filter((l) => l.orderCode === job.value?.code))
const occupied = computed(() => p.db.fixtures.filter((f) => f.orderCode === job.value?.code && f.orderCode))
const canCancel = computed(
  () =>
    occupied.value.length > 0 &&
    occupied.value.every((f) => f.state === 'ALLOCATED') &&
    occupied.value.length === lines.value.reduce((n, l) => n + l.quantity, 0),
)
const ownJob = computed(() => p.db.user.role === 'OPERATOR' && job.value?.operator === p.db.user.code)
const allowed = computed(() =>
  p.kind === 'model'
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
watch(
  () => form.value.model,
  () => (form.value.stations = []),
)
async function details() {
  if (p.kind === 'history') history.value = await api('/fixtures/' + p.item.code + '/history')
  if (p.kind === 'job' && managers.value && job.value.status === 'PENDING') {
    rows.value = await api('/orders/' + p.item.code + '/match')
    chosen.value = []
  }
}
async function reload() {
  loading.value = true
  try {
    await details()
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(async () => {
  box.value.showModal()
  await reload()
})
function close() {
  if (!saving.value) emit('close')
}
async function submit(path, body, message, stay = false) {
  if (saving.value) return
  saving.value = true
  error.value = ''
  try {
    await api(path, body)
    await p.refresh()
    if (stay) {
      note.value = ''
      await details()
    } else emit('close')
    emit('notice', message)
  } catch (e) {
    error.value = e.message
    if (e.status === 409) {
      try {
        await p.refresh()
        await details()
      } catch (refreshError) {
        error.value = refreshError.message
      }
    }
  } finally {
    saving.value = false
  }
}
function save() {
  const target = {
    order: '/orders',
    fixture: '/fixtures',
    station: '/stations',
    editStation: '/stations/' + p.item?.code,
    model: '/models',
    profile: '/profile',
    account: '/accounts',
    grant: '/accounts/' + p.item?.code + '/role',
    reset: '/accounts/' + p.item?.code + '/password',
  }[p.kind]
  submit(target, form.value, '已保存')
}
function act(f, action) {
  submit(
    '/fixtures/' + f.code + '/actions',
    { action, orderCode: f.orderCode, note: note.value },
    '夹具状态已更新',
    true,
  )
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
    @cancel.prevent="close"
    @click="
      (e) => {
        if (e.target === box) close()
      }
    "
  >
    <article>
      <header class="dialog-head">
        <div>
          <div class="kicker">
            {{
              kind === 'job' || kind === 'order'
                ? '工单管理'
                : kind === 'history' || kind === 'fixture'
                  ? '夹具台账'
                  : '工作空间'
            }}
          </div>
          <h2 id="dialog-title">
            {{ titles[kind] }}
            <span v-if="item && ['job', 'history'].includes(kind)" class="mono">{{ item.code }}</span>
          </h2>
        </div>
        <button class="icon-btn" aria-label="关闭" :disabled="saving" @click="close"><X :size="20" /></button>
      </header>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-if="loading" class="empty">正在读取数据…</p>
      <template v-else-if="kind === 'job'">
        <div class="facts">
          <div>
            <small>目标工位</small><strong>{{ job.station }} · {{ nameOf(db.stations, job.station) }}</strong>
          </div>
          <div>
            <small>操作员</small><strong>{{ nameOf(db.accounts, job.operator) }}</strong>
          </div>
          <div>
            <small>工单状态</small><span :class="['badge', job.status]">{{ phases[job.status] }}</span>
          </div>
        </div>
        <h3>需求明细</h3>
        <div class="chips">
          <span v-for="l in lines" :key="l.model"
            >{{ l.model }} 型 · {{ nameOf(db.models, l.model) }} × {{ l.quantity }}</span
          >
        </div>
        <template v-if="job.status === 'PENDING' && managers"
          ><h3>匹配候选</h3>
          <p class="help">按需求件数勾选实物后确认整单分配。</p>
          <div v-for="r in rows" :key="r.model" class="match-block">
            <div class="spread">
              <b>{{ r.model }} 型 · 需 {{ r.quantity }} 件</b
              ><span :class="r.shortage ? 'warning' : 'muted'">{{
                r.shortage ? '缺 ' + r.shortage + ' 件' : '可选 ' + r.candidates.length + ' 件'
              }}</span>
            </div>
            <label v-for="f in r.candidates" :key="f.code" class="checkrow"
              ><input type="checkbox" :value="f.code" v-model="chosen" /><b class="mono">{{ f.code }}</b
              ><span>{{ f.location }}</span></label
            >
            <p v-if="!r.candidates.length" class="help">当前没有适配且空闲的实物。</p>
          </div>
          <footer>
            <button class="secondary" @click="close">关闭</button
            ><button
              class="primary"
              :disabled="saving || !complete"
              @click="submit('/orders/' + job.code + '/assign', { fixtures: chosen }, '整单分配成功', true)"
            >
              确认分配
            </button>
          </footer>
        </template>
        <template v-if="occupied.length"
          ><h3>已占用实物</h3>
          <label v-if="ownJob"
            >办理备注（选填）<input
              v-model="note"
              :disabled="saving"
              maxlength="160"
              placeholder="填写领用用途或归还情况"
          /></label>
          <div v-for="f in occupied" :key="f.code" class="action-row">
            <span
              ><b class="mono">{{ f.code }}</b>
              <em :class="['badge', f.state]">{{ states[f.state] }}</em></span
            >
            <div v-if="ownJob">
              <button
                v-if="f.state === 'ALLOCATED'"
                class="mini"
                :disabled="saving"
                @click="act(f, 'borrow')"
              >
                登记领用</button
              ><template v-if="f.state === 'BORROWED'"
                ><button class="mini" :disabled="saving" @click="act(f, 'return')">完好归还</button
                ><button class="mini warm" :disabled="saving" @click="act(f, 'damaged')">
                  损坏归还送修
                </button></template
              >
            </div>
          </div>
          <footer v-if="managers && canCancel">
            <button
              class="secondary"
              :disabled="saving"
              @click="submit('/orders/' + job.code + '/cancel', {}, '已撤销整单分配', true)"
            >
              撤销分配
            </button>
          </footer>
        </template>
        <p v-if="job.status === 'DONE'" class="help">本工单的夹具均已归还，可在夹具台账中查询逐件履历。</p>
      </template>
      <template v-else-if="kind === 'history' && fixture">
        <div class="facts">
          <div>
            <small>型号</small><strong>{{ fixture.model }} · {{ nameOf(db.models, fixture.model) }}</strong>
          </div>
          <div>
            <small>当前位置</small><strong>{{ fixture.location }}</strong>
          </div>
          <div>
            <small>当前状态</small><span :class="['badge', fixture.state]">{{ states[fixture.state] }}</span>
          </div>
        </div>
        <div class="detail-meta">
          适配工位 {{ fit(fixture.code) }}
          <span v-if="fixture.orderCode"> · 关联工单 {{ fixture.orderCode }}</span>
        </div>
        <div v-if="managers && ['IDLE', 'MAINTENANCE'].includes(fixture.state)" class="maintenance">
          <label
            >维护备注（选填）<input
              v-model="note"
              :disabled="saving"
              maxlength="160"
              placeholder="填写送修原因或维修结果" /></label
          ><button
            class="secondary"
            :disabled="saving"
            @click="act(fixture, fixture.state === 'IDLE' ? 'service' : 'repair')"
          >
            <Wrench :size="15" />{{ fixture.state === 'IDLE' ? '登记送修' : '维修完成' }}
          </button>
        </div>
        <h3>流转履历</h3>
        <ol class="timeline">
          <li v-for="e in history?.events" :key="e.id">
            <div>
              <b>{{ e.actionName }}</b
              ><time>{{ stamp(e.happened) }}</time>
            </div>
            <small
              >{{ states[e.fromState] || '新建' }} → {{ states[e.toState] }} ·
              {{ nameOf(db.accounts, e.actor) }}<span v-if="e.orderCode"> · {{ e.orderCode }}</span></small
            >
            <p v-if="e.note">{{ e.note }}</p>
          </li>
        </ol>
        <h3>闲置区间</h3>
        <div class="idle-row" v-for="i in history?.idle" :key="i.start">
          <span>{{ stamp(i.start) }} 至 {{ i.end ? stamp(i.end) : '现在' }}</span
          ><b>{{ duration(i.seconds) }}</b>
        </div>
      </template>
      <form v-else-if="!['job', 'history'].includes(kind)" @submit.prevent="save" class="edit-form">
        <label v-if="['order', 'fixture', 'station', 'model', 'account'].includes(kind)"
          >{{ kind === 'account' ? '登录账号' : '编号'
          }}<input
            v-model.trim="form.code"
            required
            pattern="[A-Za-z0-9_\-]{1,40}"
            maxlength="40"
            placeholder="使用字母、数字、横线或下划线"
        /></label>
        <label v-if="['station', 'editStation', 'model', 'account', 'profile'].includes(kind)"
          >{{ ['profile', 'account'].includes(kind) ? '姓名' : '名称'
          }}<input v-model.trim="form.name" required maxlength="80"
        /></label>
        <p v-if="kind === 'reset'" class="help">
          为 {{ item.name }}（{{ item.code }}）设置新临时口令。此账号将退出所有会话，下次登录需要改密。
        </p>
        <label v-if="['account', 'grant', 'reset'].includes(kind)"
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
        <fieldset v-if="['fixture', 'model'].includes(kind)">
          <legend>适配工位</legend>
          <label v-for="s in allowed" :key="s.code" class="checkrow"
            ><input type="checkbox" :value="s.code" v-model="form.stations" />{{ s.code }} ·
            {{ s.name }}</label
          >
        </fieldset>
        <template v-if="kind === 'order'"
          ><div class="two-inputs">
            <label
              >目标工位<select v-model="form.station" required>
                <option v-for="s in db.stations" :value="s.code">{{ s.code }} · {{ s.name }}</option>
              </select></label
            ><label
              >负责操作员<select v-model="form.operator" required>
                <option v-for="a in db.accounts.filter((a) => a.role === 'OPERATOR')" :value="a.code">
                  {{ a.name }}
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
              <Trash2 :size="16" />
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
            <Plus :size="14" />添加需求型号
          </button></template
        >
        <footer>
          <button class="secondary" type="button" @click="close">取消</button
          ><button
            class="primary"
            :disabled="saving || (['model', 'fixture'].includes(kind) && !form.stations.length)"
          >
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </footer>
      </form>
    </article>
  </dialog>
</template>
