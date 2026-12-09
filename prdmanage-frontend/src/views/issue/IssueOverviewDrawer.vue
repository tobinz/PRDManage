<script setup lang="ts">
import { onScopeDispose, ref, watch } from 'vue'
import { issueApi, type IssueDetail } from '../../api/issue'
import DetailsDrawer from '../../components/common/DetailsDrawer.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { describeError } from '../../composables/useFormFeedback'
import { useDrawerReturn } from '../../composables/usePageReturn'
import type { EntityId } from '../../utils/decimalString'
import { ApiError } from '../../utils/http'
import IssueInfo from './IssueInfo.vue'

const props = defineProps<{ issueId: EntityId | null; from?: string; restorationKey?: string }>()
const open = defineModel<boolean>({ required: true })
const currentId = useDrawerReturn(props.restorationKey ?? 'issue-overview', 'issue', open, () => props.issueId)
const issue = ref<IssueDetail>()
const loading = ref(false)
const failure = ref('')
let generation = 0

async function load() {
  const request = ++generation
  const id = currentId()
  issue.value = undefined
  failure.value = ''
  loading.value = open.value && id !== null
  if (!open.value || !id) return
  try {
    const result = await issueApi.get(id)
    if (request === generation) issue.value = result
  } catch (error) {
    if (request !== generation) return
    failure.value = error instanceof ApiError && (error.status === 403 || error.status === 404)
      ? '工单不存在或无权访问' : describeError(error)
  } finally {
    if (request === generation) loading.value = false
  }
}

watch([open, currentId], load, { immediate: true })
onScopeDispose(() => { generation++ })
</script>

<template>
  <DetailsDrawer v-model="open" title="需求与 Bug 概览">
    <LoadFeedback :loading="loading" :failure="failure" @retry="load">
      <IssueInfo v-if="issue" :issue="issue" />
    </LoadFeedback>
    <template v-if="issue" #footer>
      <RouterLink class="button primary"
        :to="{ name: 'issue-detail', params: { id: issue.id }, query: from ? { from } : undefined }">查看详情</RouterLink>
    </template>
  </DetailsDrawer>
</template>
