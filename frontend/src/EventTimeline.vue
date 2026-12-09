<script setup>
import { nameOf, stamp, states } from './ui.js'

defineProps({ events: Array, accounts: Array, byOrder: Boolean })
</script>
<template>
  <ol class="timeline">
    <li v-for="e in events" :key="e.id">
      <div>
        <b><span v-if="byOrder" class="mono">{{ e.fixture }} · </span>{{ e.actionName }}</b>
        <time :datetime="e.happened">{{ stamp(e.happened) }}</time>
      </div>
      <small>
        {{ states[e.fromState] || '新建' }} → {{ states[e.toState] }} · {{ nameOf(accounts, e.actor) }}
        <span v-if="!byOrder && e.orderCode"> · {{ e.orderCode }}</span>
      </small>
      <p v-if="e.note">{{ e.note }}</p>
    </li>
  </ol>
</template>
