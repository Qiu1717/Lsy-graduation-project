<script setup>
import { computed, ref } from 'vue'
import { ClipboardList, Layers3, Search, X } from 'lucide-vue-next'
import { nameOf, phases, states } from './ui.js'

const props = defineProps({ db: Object })
const emit = defineEmits(['open'])
const box = ref(null), field = ref(null), query = ref(''), active = ref(false)
const hits = computed(() => {
  if (!active.value) return []
  const keyword = query.value.trim().toLowerCase()
  const { orders, stations, fixtures, models } = props.db
  const matches = (fields) => fields.join(' ').toLowerCase().includes(keyword)
  const exact = item => Number(item.code.toLowerCase() === keyword)
  const priority = (a, b) => exact(b) - exact(a)
  const jobs = orders.filter(o => matches([o.code, o.station, nameOf(stations, o.station)])).sort(priority)
  const items = fixtures.filter(f => matches([f.code, f.model, nameOf(models, f.model), f.location])).sort(priority)
  return [
    ...jobs.slice(0, 5).map(o => ({ kind: 'job', item: o, title: nameOf(stations, o.station), state: o.status })),
    ...items.slice(0, 5).map(f => ({ kind: 'history', item: f, title: nameOf(models, f.model) + ' · ' + f.location, state: f.state })),
  ].sort((a, b) => priority(a.item, b.item))
})
function show() {
  active.value = true
  query.value = ''
  box.value.showModal()
  field.value.focus()
}
function pick(hit) {
  if (!hit) return
  box.value.close()
  emit('open', hit.kind, hit.item)
}
defineExpose({ show })
</script>
<template>
  <dialog class="dialog finder" ref="box" aria-label="查找工单或夹具" @click.self="box.close()" @close="active = false">
    <article>
      <div class="dialog-head">
        <Search :size="18" :stroke-width="1.5" aria-hidden="true" />
        <input ref="field" v-model="query" type="search" aria-label="查找工单或夹具"
          placeholder="输入编号、型号、工位或位置" maxlength="80"
          @keydown.enter.prevent="!$event.isComposing && pick(hits[0])" />
        <button class="icon-btn" aria-label="关闭搜索" @click="box.close()"><X :size="18" :stroke-width="1.5" /></button>
      </div>
      <p class="muted" role="status">{{ hits.length ? '每类最多显示 5 条，回车打开首项' : '没有匹配的工单或夹具' }}</p>
      <button v-for="hit in hits" :key="hit.kind + hit.item.code" class="hit" @click="pick(hit)">
        <component :is="hit.kind === 'job' ? ClipboardList : Layers3" :size="16" :stroke-width="1.5" aria-hidden="true" />
        <span><b class="mono">{{ hit.item.code }}</b> {{ hit.title }}</span>
        <span :class="['badge', hit.state]">{{ phases[hit.state] || states[hit.state] }}</span>
      </button>
    </article>
  </dialog>
</template>
<style scoped>
.finder { margin-block: min(12vh, 104px) auto; max-height: 80dvh }
.finder .dialog-head { gap: 8px; padding-bottom: 12px }
.finder input { flex: 1; width: 0; border: none; padding-inline: 4px }
.finder svg { flex-shrink: 0; color: var(--muted) }
.finder p { margin: 12px 0 8px }
.hit {
  display: grid;
  grid-template-columns: auto 1fr auto;
  align-items: center;
  text-align: left;
  width: 100%;
  gap: 12px;
  border: none;
  padding: 12px 8px;
  min-height: 48px;
  border-radius: 8px;
  background: transparent;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.hit:hover, .hit:focus-visible, .dialog-head:focus-within ~ .hit:first-of-type { background: var(--tint) }
.hit b { margin-right: 8px }
</style>
