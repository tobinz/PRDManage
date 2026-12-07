<script setup lang="ts">
import { computed } from 'vue'
import type { RoleOption } from '../../../api/role'

const props = defineProps<{ direct: RoleOption[]; inherited?: RoleOption[]; dedupeNames?: boolean }>()
const displayedRoles = computed(() => {
  if (!props.dedupeNames) return props.direct
  const names = new Set<string>()
  return props.direct.filter(role => {
    if (names.has(role.name)) return false
    names.add(role.name)
    return true
  })
})
</script>
<template>
  <span v-if="displayedRoles.length || inherited?.length" class="role-names">
    <span v-for="role in displayedRoles" :key="'direct-' + role.id">{{ role.name }}{{ role.status === 'DISABLED' ? '（已停用）' : '' }}</span>
    <span v-for="role in inherited" :key="'inherited-' + role.id">{{ role.name }} <small class="muted">（部门）</small></span>
  </span>
  <span v-else>—</span>
</template>
<style scoped>
.role-names { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 10px; overflow-wrap: anywhere; }
.role-names span { max-width: 100%; }
.role-names small { font-size: inherit; }
</style>
