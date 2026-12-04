<script setup lang="ts">
import { onScopeDispose, ref, watch } from 'vue'
import { integrationApi, type IntegrationProject } from '../../api/integration'
import DetailsDrawer from '../../components/common/DetailsDrawer.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { describeError } from '../../composables/useFormFeedback'
import { useDrawerReturn } from '../../composables/usePageReturn'
import { ApiError } from '../../utils/http'
import IntegrationProjectInfo from './IntegrationProjectInfo.vue'

const props = defineProps<{ projectId: string | null; from?: string; restorationKey?: string }>()
const open = defineModel<boolean>({ required: true })
const currentId = useDrawerReturn(props.restorationKey ?? 'integration-project-overview', 'integration-project',
  open, () => props.projectId)
const project = ref<IntegrationProject>()
const loading = ref(false)
const failure = ref('')
let generation = 0

async function load() {
  const request = ++generation
  const id = currentId()
  project.value = undefined
  failure.value = ''
  loading.value = open.value && id !== null
  if (!open.value || !id) return
  try {
    const result = await integrationApi.project(id)
    if (request === generation) project.value = result
  } catch (error) {
    if (request !== generation) return
    failure.value = error instanceof ApiError && (error.status === 404 || error.status === 403)
      ? '集成项目不存在或无权访问'
      : describeError(error)
  } finally {
    if (request === generation) loading.value = false
  }
}

watch([open, currentId], load, { immediate: true })
onScopeDispose(() => { generation++ })
</script>

<template>
  <DetailsDrawer v-model="open" title="集成项目概览">
    <LoadFeedback :loading="loading" :failure="failure" @retry="load">
      <IntegrationProjectInfo v-if="project" :row="project" />
    </LoadFeedback>
    <template v-if="project" #footer>
      <RouterLink class="button primary" :to="{ path: '/integration-projects/' + project.id, query: from ? { from } : undefined }">
        查看完整详情
      </RouterLink>
    </template>
  </DetailsDrawer>
</template>
