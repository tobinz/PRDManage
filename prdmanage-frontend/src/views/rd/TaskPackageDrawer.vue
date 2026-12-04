<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { packageApi } from '../../api/rd'
import DetailsDrawer from '../../components/common/DetailsDrawer.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { usePageReturn } from '../../composables/usePageReturn'
import type { EntityId } from '../../utils/decimalString'
import PackageInfo from './PackageInfo.vue'
import { idFrom } from './presentation'
import { useDrawerDetails } from './useDrawerDetails'

const props = defineProps<{ projectId: EntityId | null; packageId: EntityId | null; from: string }>()
const open = defineModel<boolean>({ required: true })
const restored = shallowRef<{ projectId: EntityId; packageId: EntityId }>()
const selected = computed(() => restored.value ?? (props.projectId && props.packageId
  ? { projectId: props.projectId, packageId: props.packageId } : null))

watch([() => props.projectId, () => props.packageId], () => { restored.value = undefined })
watch(open, value => { if (!value) restored.value = undefined })
usePageReturn('rd-task-package-details', 'rd-task-package', () => {
  const key = selected.value
  return open.value && key ? { id: key.packageId, context: [key.projectId] } : undefined
}, drawer => {
  const projectId = idFrom(drawer.context?.[0])
  const packageId = idFrom(drawer.id)
  if (!projectId || !packageId) return
  restored.value = { projectId, packageId }
  open.value = true
})

const { record: item, loading, failure, retry } = useDrawerDetails(
  () => open.value ? selected.value : null,
  ({ projectId, packageId }, signal) => packageApi.get(projectId, packageId, signal),
)
</script>

<template>
  <DetailsDrawer v-model="open" title="研发任务包详情">
    <LoadFeedback :loading="loading" :failure="failure" @retry="retry">
      <PackageInfo v-if="item" :item="item" :from="from" />
    </LoadFeedback>
  </DetailsDrawer>
</template>
