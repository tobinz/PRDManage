<script setup lang="ts">
import type { PredecessorRef } from '../../api/rd'

defineProps<{ items: PredecessorRef[]; selectable?: boolean }>()
const emit = defineEmits<{ select: [PredecessorRef] }>()
</script>

<template>
  <template v-if="selectable && items.length">
    <template v-for="(item, index) in items" :key="item.id">
      <span v-if="index" aria-hidden="true">、</span>
      <button class="text-button" type="button" @click="emit('select', item)">#{{ item.sortOrder }} {{ item.name }}</button>
    </template>
  </template>
  <template v-else>{{ items.map(item => `#${item.sortOrder} ${item.name}`).join('、') || '—' }}</template>
</template>
