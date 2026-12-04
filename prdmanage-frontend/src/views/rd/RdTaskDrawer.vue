<script setup lang="ts">
import { computed } from 'vue'
import { projectApi, taskApi, type ProjectStatus } from '../../api/rd'
import DetailsDrawer from '../../components/common/DetailsDrawer.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { useDrawerReturn } from '../../composables/usePageReturn'
import { useSessionStore } from '../../stores/session'
import type { EntityId } from '../../utils/decimalString'
import TaskInfo from './TaskInfo.vue'
import { useDrawerDetails } from './useDrawerDetails'

const props = defineProps<{
  taskId: EntityId | null
  from: string
  title: string
  projectStatus?: ProjectStatus
}>()
const open = defineModel<boolean>({ required: true })
const session = useSessionStore()
const currentId = useDrawerReturn('rd-task-details', 'rd-task', open, () => props.taskId)
const { record: task, loading, failure, retry } = useDrawerDetails(
  () => open.value ? currentId() : null,
  taskApi.get,
)
const { record: project, loading: checkingProject } = useDrawerDetails(
  () => props.projectStatus === undefined && task.value?.projectName && !task.value.archived
    && session.can('RD_TASK', 'EDIT') ? task.value.projectId : null,
  projectApi.get,
)
const canEdit = computed(() => !!task.value && !task.value.archived && session.can('RD_TASK', 'EDIT')
  && !checkingProject.value && (props.projectStatus ?? project.value?.status) !== 'CLOSED')
</script>

<template>
  <DetailsDrawer v-model="open" :title="title">
    <LoadFeedback :loading="loading" :failure="failure" @retry="retry">
      <TaskInfo v-if="task" :task="task" :from="from" />
    </LoadFeedback>
    <template v-if="task" #footer>
      <RouterLink v-if="canEdit" class="button" :to="{ path: '/tasks/' + task.id + '/edit', query: { from } }">编辑</RouterLink>
      <RouterLink class="button primary" :to="{ path: '/tasks/' + task.id, query: { from } }">查看详情</RouterLink>
    </template>
  </DetailsDrawer>
</template>
