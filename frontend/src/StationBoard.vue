<script setup>
import { computed, nextTick, ref } from 'vue'
import { ChevronDown, ChevronRight } from 'lucide-vue-next'
import { states, phases } from './ui.js'

const props = defineProps({ stations: Array, compact: Boolean })
defineEmits(['open', 'all', 'ledger'])
const expanded = ref('')
const detail = ref(null)
async function toggle(code) {
  expanded.value = expanded.value === code ? '' : code
  await nextTick()
  if (detail.value && detail.value.getBoundingClientRect().top > window.innerHeight - 120)
    detail.value.scrollIntoView({ block: 'start' })
}
const shown = computed(() => props.compact ? props.stations.slice(0, 3) : props.stations)
const selected = computed(() => shown.value.find(s => s.code === expanded.value))
const issues = s => s.orders.filter(o => o.shortage).length
</script>
<template>
  <section class="panel stations">
    <div class="panel-head">
      <h2>{{ compact ? '工位看板' : '工位概览' }}</h2>
      <button v-if="compact" class="link" @click="$emit('all')">全部工位<ChevronRight :size="16" :stroke-width="1.5" /></button>
      <span v-else class="muted">{{ shown.length }} 个工位</span>
    </div>
    <div class="positions" v-if="shown.length">
      <button v-for="s in shown" :key="s.code" class="position" :aria-expanded="s.code === expanded"
        @click="toggle(s.code)">
        <span class="position-title">
          <b class="station-code mono">{{ s.code }}</b>
          <strong>{{ s.name }}</strong>
          <ChevronDown :size="16" :stroke-width="1.5" aria-hidden="true" />
        </span>
        <span class="figures">
          <span v-if="s.enabled"><b>{{ s.counts.IDLE }}</b> / {{ s.fixtures.length }} 件可用</span>
          <span v-else class="badge CANCELLED">工位停用</span>
          <span v-if="issues(s)" class="warning">{{ issues(s) }} 张缺件</span>
          <span v-else>{{ s.orders.length }} 张未完工单</span>
        </span>
        <span class="track" aria-hidden="true">
          <i v-for="(count, key) in s.counts" :key="key" :class="key" :style="{ flex: count }"></i>
        </span>
        <span class="breakdown">
          <span v-for="(count, key) in s.counts" v-show="count" :key="key" :class="key">
            {{ states[key] }} {{ count }}
          </span>
          <span v-if="!s.fixtures.length">尚无适配夹具</span>
        </span>
      </button>
    </div>
    <p v-else class="empty">暂无工位</p>
    <div v-if="selected" class="station-detail" ref="detail">
      <div class="spread">
        <h3>{{ selected.code }} · {{ selected.name }}</h3>
        <button class="link" @click="$emit('ledger', selected.code)">查看台账<ChevronRight :size="16" /></button>
      </div>
      <div class="details-grid">
        <div>
          <h4>适配夹具</h4>
          <button v-for="f in selected.fixtures" :key="f.code" @click="$emit('open', 'history', f)">
            <b class="mono">{{ f.code }}</b><span>{{ f.model }} 型 · {{ f.location }}</span>
            <span :class="['badge', f.state]">{{ states[f.state] }}</span>
          </button>
          <p v-if="!selected.fixtures.length">暂无适配实物</p>
        </div>
        <div>
          <h4>未完工单</h4>
          <button v-for="o in selected.orders" :key="o.code" @click="$emit('open', 'job', o)">
            <b class="mono">{{ o.code }}</b>
            <span class="warning" v-if="o.shortage">缺 {{ o.shortage }} 件</span>
            <span class="warning" v-else-if="o.status === 'PENDING' && !selected.enabled">需更换工位</span>
            <span v-else>{{ phases[o.status] }}</span>
            <ChevronRight :size="16" :stroke-width="1.5" aria-hidden="true" />
          </button>
          <p v-if="!selected.orders.length">暂无未完工单</p>
        </div>
      </div>
      <p class="muted">按适配关系统计，同一实物可出现在多个工位。缺件数按每张工单独立估算。</p>
    </div>
  </section>
</template>
<style scoped>
.stations { margin-bottom: 20px }
.positions, .details-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)) }
.position {
  text-align: left;
  border: 0;
  background: var(--paper);
  padding: 16px 20px 20px;
  box-shadow: 1px 0 var(--line), 0 1px var(--line);
  margin: 0 1px 1px 0;
  outline-offset: -3px;
  overflow-wrap: anywhere;
}
.position:hover, .details-grid button:hover { background: var(--surface) }
.position[aria-expanded=true] { background: var(--tint); box-shadow: inset 0 -2px var(--accent) }
.position[aria-expanded=true] svg { transform: rotate(180deg) }
.position-title, .figures, .breakdown, .breakdown > span, .details-grid button {
  display: flex;
  align-items: center;
  gap: 8px;
}
.position-title { font-size: 15px }
.position-title b { margin: 0; font-size: 14px; padding: 4px 8px; color: var(--accent-dark) }
.position-title strong { font-weight: 600 }
.position-title svg { margin-left: auto; color: var(--muted) }
.figures, .breakdown { color: var(--muted); font-size: 13px; flex-wrap: wrap; font-variant-numeric: tabular-nums }
.figures { margin: 12px 0 8px; justify-content: space-between; align-items: baseline }
.figures b { font-size: 22px; font-weight: 600; color: var(--ink) }
.track { height: 8px; display: flex; border-radius: 2px; background: var(--line); overflow: hidden }
.track i, .breakdown > span::before { background: var(--state-color) }
.breakdown { gap: 4px 16px; margin-top: 12px }
.breakdown > span { gap: 6px }
.breakdown > span[class]::before { content: ''; width: 8px; height: 8px; border-radius: 2px }
.station-detail { padding: 16px 20px; border-top: 1px solid var(--line) }
.spread { display: flex; justify-content: space-between; gap: 12px }
.spread .link { flex-shrink: 0 }
h3 { font-size: 16px; overflow-wrap: anywhere }
h4, .station-detail p { margin: 8px 0; font-size: 13px; font-weight: 400; color: var(--muted) }
.details-grid { grid-template-columns: repeat(2, minmax(0,1fr)); gap: 32px; margin: 8px 0 16px }
.details-grid button {
  text-align: left; width: 100%; padding: 8px 0; font-size: 14px;
  min-height: 44px; border: none; border-top: 1px solid var(--line); background: transparent;
  overflow-wrap: anywhere;
}
.details-grid b { color: var(--accent-dark) }
.details-grid button > :last-child { flex: none; margin-left: auto }
@media (max-width: 1120px) {
  .positions { grid-template-columns: repeat(2, minmax(0, 1fr)) }
}
@media (max-width: 840px) {
  .positions, .details-grid { grid-template-columns: minmax(0, 1fr); gap: 0 }
  .position, .station-detail { padding: 16px }
  .position[aria-expanded=true] { box-shadow: inset 3px 0 var(--accent) }
  .positions:has([aria-expanded=true]) .position:not([aria-expanded=true]) .breakdown,
  .positions:has([aria-expanded=true]) .position:not([aria-expanded=true]) .track { display: none }
}
</style>
