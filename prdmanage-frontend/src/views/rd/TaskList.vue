<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter, type LocationQuery, type LocationQueryRaw } from 'vue-router'
import { isPerformanceTaskMetric } from '../../api/performance'
import { allPages, projectApi, type Project, type TaskPackage } from '../../api/rd'
import { useListDrillBack, useListReturn } from '../../composables/useListReturn'
import { useSessionStore } from '../../stores/session'
import type { EntityId } from '../../utils/decimalString'
import TaskTable from './TaskTable.vue'
import TaskPackageTable from './TaskPackageTable.vue'
import TaskGanttPanel from './TaskGanttPanel.vue'
import RdProjectDrawer from './RdProjectDrawer.vue'
import RdTaskDrawer from './RdTaskDrawer.vue'
import TaskPackageDrawer from './TaskPackageDrawer.vue'
import type { GanttMode } from './ganttModel'
import { idFrom, objectBackLabel } from './presentation'

const views = [
  { id: 'tasks', label: '研发任务' },
  { id: 'packages', label: '研发任务包' },
  { id: 'gantt', label: '甘特图' },
] as const
type View = typeof views[number]['id']
const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const returningToList = useListReturn()
const drillBack = useListDrillBack()
const view = computed<View>(() => views.find(item => item.id === route.query.view)?.id ?? 'tasks')
const assessment = computed(() => assessmentFrom(route.query))
const mode = computed<GanttMode>(() => route.query.ganttMode === 'PACKAGE' ? 'PACKAGE' : 'PROJECT')
const projectId = computed(() => idFrom(route.query.projectId))
const packageId = computed(() => idFrom(route.query.packageId))
const projects = shallowRef<Project[]>([])
const selectedTaskId = ref<EntityId | null>(null)
const selectedPackage = shallowRef<{ projectId: EntityId; packageId: EntityId }>()
const taskOpen = ref(false)
const packageOpen = ref(false)
const projectDrawerOpen = ref(false)
const drawerProjectId = ref<EntityId | null>(null)
const refreshKey = ref(0)
let loadingProjects = false

function assessmentFrom(query: LocationQuery) {
  if (!Object.hasOwn(query, 'assessmentMonth') && !Object.hasOwn(query, 'assessmentMetric')) return undefined
  const { assessmentMonth, assessmentMetric, ownerId } = query
  if (typeof assessmentMonth !== 'string' || !/^[1-9]\d{3}-(?:0[1-9]|1[0-2])$/.test(assessmentMonth)
    || !isPerformanceTaskMetric(assessmentMetric) || !idFrom(ownerId)) return null
  return { month: assessmentMonth, metric: assessmentMetric }
}

function resetInvalidAssessment() {
  void router.replace({ name: 'tasks', query: { mine: 'false', from: drillBack.value || undefined } })
}

function showView(next: View) {
  if (next === view.value) return
  const query: LocationQueryRaw = { ...route.query, view: next === 'tasks' ? undefined : next, ganttMode: undefined }
  if (next === 'gantt') query.ganttMode = projectId.value && packageId.value ? 'PACKAGE' : 'PROJECT'
  void router.push({ path: '/tasks', query })
}

function setMode(value: GanttMode) {
  void router.replace({ path: '/tasks', query: { ...route.query, ganttMode: value, packageId: value === 'PACKAGE' ? packageId.value : undefined } })
}

function setProject(value: EntityId | null) {
  void router.replace({ path: '/tasks', query: { ...route.query, projectId: value ?? undefined, packageId: undefined } })
}

function setPackage(value: EntityId | null) {
  void router.replace({ path: '/tasks', query: { ...route.query, packageId: value ?? undefined } })
}

function showTask(id: EntityId) {
  selectedTaskId.value = id
  taskOpen.value = true
}

function showPackage(item: TaskPackage) {
  selectPackage(item.projectId, item.id)
}

function selectPackage(projectId: EntityId, packageId: EntityId) {
  selectedPackage.value = { projectId, packageId }
  packageOpen.value = true
}

function openProjectDrawer(id: EntityId) {
  drawerProjectId.value = id
  projectDrawerOpen.value = true
}

async function loadProjects() {
  if (view.value === 'gantt' || loadingProjects || !session.can('RD_PROJECT', 'VIEW')) return
  loadingProjects = true
  try {
    projects.value = await allPages(params => projectApi.list(params))
  } catch {
    projects.value = []
  } finally {
    loadingProjects = false
  }
}

function refreshProjectLists() {
  refreshKey.value++
  void loadProjects()
}

watch(view, loadProjects, { immediate: true })
</script>

<template>
  <div v-if="drillBack" class="form-context">
    <RouterLink class="text-button" data-page-return :to="drillBack">← {{ objectBackLabel(drillBack, '返回') }}</RouterLink>
  </div>
  <nav class="actions task-views" aria-label="任务管理视图">
    <button v-for="option in views" :key="option.id" class="button" :class="{ active: view === option.id }"
      type="button" :aria-pressed="view === option.id" @click="showView(option.id)">{{ option.label }}</button>
  </nav>
  <div v-if="view === 'tasks' && assessment === null" class="load-feedback surface">
    <p role="alert">考核筛选无效，请重置后查询研发任务。</p>
    <button type="button" class="button" @click="resetInvalidAssessment">重置</button>
  </div>
  <TaskTable v-else-if="view === 'tasks'" :projects="projects" :returning="returningToList" :refresh-key="refreshKey"
    :assessment="assessment ?? undefined" :source="drillBack"
    @select="showTask($event.id)" @select-task="showTask" @select-package="selectPackage" @select-project="openProjectDrawer" />
  <TaskPackageTable v-else-if="view === 'packages'" :projects="projects" :refresh-key="refreshKey"
    @select="showPackage" @select-project="openProjectDrawer" />
  <TaskGanttPanel v-else :mode="mode" :project-id="projectId" :package-id="packageId"
    @update:mode="setMode" @update:project-id="setProject" @update:package-id="setPackage"
    @select-task="showTask($event.id)" @select-package="showPackage" />
  <RdTaskDrawer v-model="taskOpen" :title="view === 'gantt' ? '研发任务详情' : '研发任务概览'"
    :task-id="selectedTaskId" :from="route.fullPath" />
  <TaskPackageDrawer v-model="packageOpen" :project-id="selectedPackage?.projectId ?? null"
    :package-id="selectedPackage?.packageId ?? null" :from="route.fullPath" />
  <RdProjectDrawer v-model="projectDrawerOpen" :project-id="drawerProjectId" :from="route.fullPath"
    @changed="refreshProjectLists" @removed="refreshProjectLists" />
</template>

<style scoped>
.task-views { margin-bottom: 14px; }
</style>
