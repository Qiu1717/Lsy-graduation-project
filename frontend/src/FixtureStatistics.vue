<script setup>
import { onMounted, ref } from 'vue'
import { api, duration, stamp, states } from './ui.js'

defineProps({ models: Array, stations: Array })
const filters = ref({ model: '', station: '', state: '', idleDays: '' })
const result = ref(null)
const loading = ref(false)
const error = ref('')
const measures = [
  ['累计闲置', 'idleSeconds'],
  ['当前连续闲置合计', 'currentIdleSeconds'],
  ['累计待领', 'allocatedSeconds'],
  ['累计借出', 'borrowedSeconds'],
  ['累计维修', 'maintenanceSeconds'],
]

async function search() {
  if (loading.value) return
  error.value = ''
  loading.value = true
  try {
    const params = new URLSearchParams(Object.entries(filters.value).filter(([, value]) => value))
    result.value = await api('/fixture-statistics?' + params)
  } catch (e) {
    error.value = e.message
    result.value = null
  } finally {
    loading.value = false
  }
}

function clear() {
  filters.value = { model: '', station: '', state: '', idleDays: '' }
  search()
}

onMounted(search)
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
