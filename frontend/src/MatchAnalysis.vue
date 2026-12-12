<script setup>
import { computed } from 'vue'
import { states, stamp } from './ui.js'

const props = defineProps({ plan: Object, stationAvailable: Boolean, disabled: Boolean })
const chosen = defineModel({ type: Array, required: true })
const groups = computed(() => {
  const { job, matches, review, fits } = props.plan
  const stations = new Map()
  for (const { owner, station } of fits) {
    if (!stations.has(owner)) stations.set(owner, [])
    stations.get(owner).push(station)
  }
  const idle = new Map(review.map((f) => [f.code, f.idleSince]))
  return matches.map((row) => {
    // 可选范围以服务端匹配结果为准，按连续闲置起点从早到晚排列。
    const available = row.candidates
      .map((f) => ({ ...f, idleSince: idle.get(f.code) }))
      .sort((a, b) => (a.idleSince || 'Z').localeCompare(b.idleSince || 'Z'))
    const codes = new Set(available.map((f) => f.code))
    const excluded = []
    let repairing = 0
    for (const f of review) {
      if (f.model !== row.model || codes.has(f.code)) continue
      const targets = stations.get(f.code) || []
      const reasons = []
      if (!props.stationAvailable) reasons.push('目标工位已停用')
      if (!targets.includes(job.station)) {
        reasons.push(targets.length ? '仅适配 ' + targets.join('、') + ' 工位' : '无有效适配工位')
      } else if (f.state === 'MAINTENANCE') repairing++
      if (f.state !== 'IDLE') reasons.push([states[f.state], f.orderCode].filter(Boolean).join(' · '))
      excluded.push({ code: f.code, reason: reasons.join('，') })
    }
    return { model: row.model, quantity: row.quantity, shortage: row.shortage, available, excluded, repairing }
  })
})
const selected = computed(() => {
  const codes = new Set(chosen.value)
  return Object.fromEntries(groups.value.map((r) => [r.model, r.available.filter((f) => codes.has(f.code)).length]))
})
</script>

<template>
  <div v-for="r in groups" :key="r.model" class="match-block">
    <div class="spread">
      <b>{{ r.model }} 型 · 需 {{ r.quantity }} 件</b>
      <span v-if="r.shortage" class="warning">可选 {{ r.available.length }} 件 · 缺 {{ r.shortage }} 件</span>
      <span v-else class="muted" aria-live="polite">可选 {{ r.available.length }} 件 · 已选 {{ selected[r.model] }} 件</span>
    </div>
    <label v-for="(f, i) in r.available" :key="f.code" class="checkrow">
      <input v-model="chosen" type="checkbox" :value="f.code"
        :disabled="disabled || (!chosen.includes(f.code) && selected[r.model] >= r.quantity)" />
      <span>
        <b class="mono">{{ f.code }}</b>
        <strong v-if="i < r.quantity && f.idleSince">推荐</strong>
        {{ f.location }}
      </span>
      <small v-if="f.idleSince">闲置自 {{ stamp(f.idleSince).slice(0, 16) }}</small>
    </label>
    <p v-if="stationAvailable && !r.available.length" class="help">当前没有适配且空闲的实物。</p>
    <p v-if="stationAvailable && r.shortage && r.repairing" class="help">
      适配该工位的夹具有 {{ r.repairing }} 件正在维修，修复后可重新匹配。
    </p>
    <details v-if="r.excluded.length">
      <summary>未入选原因（{{ r.excluded.length }} 件）</summary>
      <div v-for="f in r.excluded" :key="f.code" class="reason">
        <b class="mono">{{ f.code }}</b>{{ f.reason }}
      </div>
    </details>
  </div>
</template>

<style scoped>
.match-block {
  overflow-wrap: anywhere;
  line-height: 1.6;
}
.spread { flex-wrap: wrap; margin-bottom: 4px; }
.checkrow { padding-block: 4px; cursor: pointer; }
.checkrow:has(:disabled) { cursor: not-allowed; color: var(--faint); }
.checkrow input { flex: none; margin: 0; }
.checkrow b, .reason b { color: var(--ink); margin-right: 4px; }
.checkrow strong {
  padding: 2px 4px;
  margin-right: 4px;
  border-radius: 4px;
  font-size: 12px;
  color: #096253;
  background: #e6f6f1;
}
.checkrow small { color: var(--muted); margin-left: auto; white-space: nowrap; font-size: 12px; }
details { margin-top: 4px; border-top: 1px solid var(--line); font-size: 13px; }
summary { padding-top: 8px; cursor: pointer; color: var(--accent-dark); }
summary:hover { text-decoration: underline; }
.reason { display: flex; gap: 8px; padding-top: 8px; color: var(--muted); }
.reason b { max-width: 40%; }
@media (max-width: 560px) {
  .dialog .checkrow { display: grid; grid-template-columns: auto 1fr; row-gap: 0; }
  .checkrow small { grid-column: 2; margin-left: 0; white-space: normal; }
}
</style>
