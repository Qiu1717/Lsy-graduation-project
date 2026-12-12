<script setup>
import { computed, onActivated, ref } from 'vue'
import { api, duration, stamp, states } from './ui.js'

defineProps({ models: Array, stations: Array })
defineEmits(['fixture'])
const filters = ref({ model: '', station: '', state: '', idleDays: '' })
const result = ref(null)
const loading = ref(false)
const error = ref('')
const intervals = [
  ['闲置', 'idleSeconds', 'IDLE'],
  ['待领', 'allocatedSeconds', 'ALLOCATED'],
  ['借出', 'borrowedSeconds', 'BORROWED'],
  ['维修', 'maintenanceSeconds', 'MAINTENANCE'],
]
const measures = intervals.map(([label, key]) => ['累计' + label, key])
measures.splice(1, 0, ['当前连续闲置合计', 'currentIdleSeconds'])

const rankings = {
  longestIdle: { title: '连续闲置', hint: '仅计当前空闲实物，自最近一次进入空闲时起算。', format: duration },
  utilization: { title: '利用率', hint: '累计借出时长占入库以来总时长的比例，仅列有借出时长的实物。',
    format: (n) => n < 0.1 ? '不足 0.1%' : n.toFixed(1) + '%' },
  repairs: { title: '送修次数', hint: '累计登记送修和损坏归还次数，含正在维修的实物。', format: (n) => n + ' 次' },
}
const ranking = ref('longestIdle')
const selectedDay = ref(null)
const days = computed(() => result.value.movements.filter((d) => d.date >= result.value.firstRecord))
const peak = computed(() => Math.max(0, ...days.value.flatMap((d) => [d.borrowed, d.returned])))
const movements = [['borrowed', '领用', 'BORROWED'], ['returned', '归还', 'IDLE']]
const count = (key) => days.value.reduce((total, d) => total + d[key], 0)
const describe = (d) => d.date.slice(5) + '　领用 ' + d.borrowed + ' 件次，归还 ' + d.returned + ' 件次'

const comparison = computed(() => result.value.models.map(({ model, name, summary }) => {
  const total = intervals.reduce((sum, [, key]) => sum + summary[key], 0)
  const breakdown = total
    ? intervals.map(([label, key]) => label + ' ' + (100 * summary[key] / total).toFixed(1) + '%').join('，')
    : '暂无累计时长'
  return { model, name, summary, total, breakdown }
}))

async function search() {
  if (loading.value) return false
  error.value = ''
  loading.value = true
  try {
    const params = new URLSearchParams(Object.entries(filters.value).filter(([, value]) => value))
    result.value = await api('/fixture-statistics?' + params)
    selectedDay.value = days.value.findLast((d) => d.borrowed || d.returned)
  } catch (e) {
    error.value = e.message
    result.value = null
    return false
  } finally {
    loading.value = false
  }
}

function clear() {
  filters.value = { model: '', station: '', state: '', idleDays: '' }
  search()
}

onActivated(search)
defineExpose({ search })
</script>

<template>
  <section class="panel statistics">
    <form class="ledger-filters" @submit.prevent="search">
      <label>型号
        <select v-model="filters.model" aria-label="型号" :disabled="loading">
          <option value="">全部型号</option>
          <option v-for="m in models" :key="m.code" :value="m.code">{{ m.code }} · {{ m.name }}</option>
        </select>
      </label>
      <label>适配工位
        <select v-model="filters.station" aria-label="适配工位" :disabled="loading">
          <option value="">全部工位</option>
          <option v-for="s in stations" :key="s.code" :value="s.code">{{ s.code }} · {{ s.name }}</option>
        </select>
      </label>
      <label>当前状态
        <select v-model="filters.state" aria-label="当前状态" :disabled="loading">
          <option value="">全部状态</option>
          <option v-for="(label, state) in states" :key="state" :value="state">{{ label }}</option>
        </select>
      </label>
      <label>最少连续闲置天数
        <input v-model.number="filters.idleDays" type="number" min="0" max="3650" step="1"
          placeholder="不限" :disabled="loading" />
      </label>
      <div class="ledger-pages">
        <button class="primary" :disabled="loading">查看统计</button>
        <button type="button" class="link" :disabled="loading" @click="clear">清空筛选</button>
      </div>
    </form>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-else-if="loading" class="empty" role="status">正在汇总时长…</p>
    <template v-else-if="result">
      <div class="statistics-total" aria-label="时长汇总">
        <div class="statistics-caption">
          <p role="status">纳入 {{ result.total.fixtures }} 件，当前空闲 {{ result.total.idleFixtures }} 件</p>
          <small>截至 <time :datetime="result.measuredAt">{{ stamp(result.measuredAt) }}</time></small>
        </div>
        <dl v-if="result.total.fixtures" class="facts statistics-facts">
          <div v-for="[label, key] in measures" :key="key">
            <dt>{{ label }}</dt>
            <dd class="mono">{{ duration(result.total[key]) }}</dd>
          </div>
        </dl>
        <p v-if="result.total.fixtures" class="help">累计时长为筛中各件夹具从入库起的时长之和。</p>
      </div>
      <div v-if="result.total.fixtures" class="insights">
        <section aria-label="借还趋势">
          <div class="panel-head">
            <h2>近 30 天借还趋势</h2>
            <div class="comparison-key">
              <span v-for="[key, label, state] in movements" :key="key">
                <i :style="{ background: 'var(--' + state + ')' }"></i>{{ label }} {{ count(key) }} 件次
              </span>
            </div>
          </div>
          <template v-if="peak">
            <p class="reading">{{ describe(selectedDay) }}</p>
            <div class="trend" aria-label="按日借还件次，可用左右方向键切换">
              <button v-for="day in days" :key="day.date" :aria-label="describe(day)"
                :tabindex="day === selectedDay ? 0 : -1" :aria-pressed="day === selectedDay"
                @click="selectedDay = day" @focus="selectedDay = day" @mouseenter="selectedDay = day"
                @keydown.left.prevent="$event.currentTarget.previousElementSibling?.focus()"
                @keydown.right.prevent="$event.currentTarget.nextElementSibling?.focus()">
                <i v-for="[key, , state] in movements" :key="key"
                  :style="{ background: 'var(--' + state + ')', height: 100 * day[key] / peak + '%' }"></i>
              </button>
            </div>
            <div class="dates">
              <span v-for="d in days.filter((_, i) => i === 0 || i === days.length - 1 ||
                (days.length > 7 && i === Math.floor(days.length / 2)))" :key="d.date">{{ d.date.slice(5) }}</span>
            </div>
          </template>
          <p v-else class="empty">近 30 天暂无借还记录。</p>
          <p class="help" v-if="days.length && days.length < 30">
            首条记录在 {{ result.firstRecord }}，仅统计已有记录的 {{ days.length }} 天。
          </p>
        </section>
        <section aria-label="夹具排行">
          <div class="panel-head">
            <h2>实物前五</h2>
            <div class="tabs">
              <button v-for="(config, key) in rankings" :key="key" :aria-pressed="ranking === key"
                @click="ranking = key">{{ config.title }}</button>
            </div>
          </div>
          <ol v-if="result[ranking].length">
            <li v-for="row in result[ranking]" :key="row.code">
              <button class="code-link" @click="$emit('fixture', row.code)">{{ row.code }}</button>
              <span>{{ row.model }} 型</span>
              <span>{{ rankings[ranking].format(row.value) }}</span>
            </li>
          </ol>
          <p v-else class="empty">暂无{{ rankings[ranking].title }}数据。</p>
          <p class="help">{{ rankings[ranking].hint }}</p>
        </section>
      </div>
      <section v-if="result.models.length" class="comparison" aria-labelledby="comparison-title">
        <div class="panel-head">
          <h2 id="comparison-title">各型号时长占比</h2>
          <div class="comparison-key">
            <span v-for="[label, key, state] in intervals" :key="key">
              <i :style="{ background: 'var(--' + state + ')' }"></i>{{ label }}
            </span>
          </div>
        </div>
        <ul>
          <li v-for="row in comparison" :key="row.model">
            <span><b class="mono">{{ row.model }}</b> · {{ row.name }}</span>
            <div class="duration-bar" role="img" :aria-label="row.breakdown" :title="row.breakdown">
              <i v-for="[, key, state] in intervals" :key="key"
                :style="{ flex: row.summary[key], background: 'var(--' + state + ')' }"></i>
            </div>
            <span class="total-time">{{ row.total ? duration(row.total) : '暂无时长' }}</span>
          </li>
        </ul>
      </section>
      <section v-if="result.models.length" class="registry statistics-table" aria-labelledby="statistics-models">
        <div class="panel-head"><h2 id="statistics-models">按型号汇总</h2></div>
        <div class="table-scroll">
          <table>
            <thead>
              <tr>
                <th scope="col">型号</th>
                <th scope="col">实物数量</th>
                <th v-for="[label, key] in measures" :key="key" scope="col">{{ label }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in result.models" :key="row.model">
                <td class="record-code"><b class="mono">{{ row.model }}</b> · {{ row.name }}</td>
                <td data-label="实物数量" class="quantity">{{ row.summary.fixtures }} 件</td>
                <td v-for="[label, key] in measures" :key="key" :data-label="label">{{ duration(row.summary[key]) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
      <p v-else class="empty">没有符合条件的夹具。</p>
    </template>
  </section>
</template>

<style scoped>
.insights {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(380px, 1fr);
  gap: 1px;
  background: var(--line);
  border-top: 1px solid var(--line);
  font-variant-numeric: tabular-nums;
}
.insights section {
  background: var(--paper);
  padding: 0 20px 16px;
  min-width: 0;
}
.insights .panel-head {
  flex-wrap: wrap;
  padding-inline: 0;
  border: none;
}
.insights ol {
  padding: 0;
  counter-reset: rank;
}
.insights li {
  display: grid;
  grid-template-columns: 16px 1fr 1fr auto;
  align-items: center;
  gap: 8px;
  min-height: 36px;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.insights li::before {
  counter-increment: rank;
  content: counter(rank);
  color: var(--faint);
}
.insights .code-link {
  white-space: normal;
  text-align: left;
}
.insights li span:first-of-type,
.dates {
  font-size: 13px;
  color: var(--muted);
}
.insights .help {
  margin-top: 8px;
}
.reading { font-size: 14px; }
.trend {
  margin-top: 12px;
  height: 132px;
  display: flex;
  justify-content: space-evenly;
  border-block: 1px solid var(--line);
  background: linear-gradient(var(--line), var(--line)) center / 100% 1px no-repeat;
}
.trend button {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: 1px;
  border: none;
  padding: 0;
  background: transparent;
  flex: 1;
}
.trend button[aria-pressed='true'] {
  background: var(--tint);
}
.trend i {
  width: min(36%, 16px);
  border-radius: 2px 2px 0 0;
}
.dates {
  display: flex;
  justify-content: space-between;
  margin-top: 4px;
}
.dates span:only-child { margin: auto; }
@media (max-width: 1100px) {
  .insights { grid-template-columns: minmax(0, 1fr); }
}
.comparison {
  border-block: 1px solid var(--line);
}
.comparison .panel-head {
  flex-wrap: wrap;
  border-bottom: 0;
}
.comparison-key,
.comparison-key span {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 16px;
  color: var(--muted);
  font-size: 13px;
}
.comparison-key span {
  gap: 6px;
}
.comparison-key i {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.comparison ul {
  padding: 0 20px 16px;
  max-height: 320px;
  overflow-y: auto;
}
.comparison li {
  display: grid;
  grid-template-columns: minmax(112px, 20%) 1fr 128px;
  align-items: center;
  gap: 8px 16px;
  padding: 8px 0;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.duration-bar {
  display: flex;
  height: 12px;
  border-radius: 4px;
  background: var(--line);
  overflow: hidden;
}
.total-time {
  color: var(--muted);
  font-variant-numeric: tabular-nums;
  text-align: right;
  font-size: 13px;
}
@media (max-width: 720px) {
  .comparison li {
    grid-template-columns: 1fr auto;
  }
  .duration-bar {
    grid-column: 1 / -1;
    grid-row: 2;
  }
}
</style>
