<script setup lang="ts">
import type { PerformancePerson } from '../../api/performance'

defineProps<{ person: PerformancePerson }>()
defineEmits<{ open: [] }>()
</script>

<template>
  <button class="text-button" type="button" @click="$emit('open')">{{ person.displayName }}</button>
  <small class="muted">
    {{ person.userNo }}<template v-if="person.status === 'DISABLED'"> · 已停用</template
    ><template v-if="person.employmentStatus === 'LEFT'"> · 已离职</template>
  </small>
</template>

<style scoped>
small { display: block; margin-top: 3px; overflow-wrap: anywhere; }
</style>
