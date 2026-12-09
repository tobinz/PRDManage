<script setup lang="ts">
import { computed, onMounted, ref, useTemplateRef } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { performanceApi, performanceMetrics, type PerformanceMetric, type PerformancePerson, type PerformanceRow } from '../../api/performance'
import BusinessResults from '../../components/common/BusinessResults.vue'
import ExportDialog from '../../components/common/ExportDialog.vue'
import ListFilters from '../../components/common/ListFilters.vue'
import PageSectionNav from '../../components/common/PageSectionNav.vue'
import PersonDetailDrawer from '../../components/common/PersonDetailDrawer.vue'
import { useBusinessList } from '../../composables/useBusinessList'
import { useListState } from '../../composables/useListState'
import { usePageReady, usePageReturn } from '../../composables/usePageReturn'
import { useSessionStore } from '../../stores/session'
import { formatAdjustmentScore } from '../performanceAdjustment/presentation'
import PerformanceAnalysisPanel from './PerformanceAnalysisPanel.vue'
import PerformancePersonCell from './PerformancePersonCell.vue'
import PerformanceTaskTable from './PerformanceTaskTable.vue'
import PerformanceIssueDrawer from './PerformanceIssueDrawer.vue'
import ScoreDetailDrawer from './ScoreDetailDrawer.vue'

const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const currentMonth = new Intl.DateTimeFormat('sv-SE', {
  year: 'numeric', month: '2-digit', timeZone: 'Asia/Shanghai',
}).format()
const isMonth = (value: unknown): value is string =>
  typeof value === 'string' && /^[1-9]\d{3}-(?:0[1-9]|1[0-2])$/.test(value)
const defaults = { month: currentMonth, q: '', includeInactive: '', includeDeparted: '' }
const sections = [
  { headingId: 'performance-issue-heading', label: '需求与BUG考核' },
  { headingId: 'performance-task-heading', label: '研发任务考核' },
  { headingId: 'performance-analysis-heading', label: '绩效分析' },
]
const applied = {
  month: isMonth(route.query.month) ? route.query.month : currentMonth,
  q: typeof route.query.q === 'string' ? route.query.q.trim().slice(0, 120) : '',
  includeInactive: route.query.includeInactive === 'true' ? 'true' : '',
  includeDeparted: route.query.includeDeparted === 'true' ? 'true' : '',
}
const { state, query, changeSize } = useListState('performance', defaults)
const task = useListState('performance-tasks', defaults)
function updateFilters(values: typeof defaults) {
  state.draft = { ...values }
  task.state.draft = { ...values }
  query()
  task.query()
}
if (Object.entries(applied).some(([key, value]) => state.filters[key as keyof typeof applied] !== value)) {
  updateFilters(applied)
}
const peopleFilter = computed(() => ({
  includeInactive: state.filters.includeInactive === 'true',
  includeDeparted: state.filters.includeDeparted === 'true',
}))
const filters = computed(() => ({
  ...peopleFilter.value,
  month: state.filters.month,
  q: state.filters.q || undefined,
}))
const { rows, total, loading, failure, load } = useBusinessList(state, filters, performanceApi.list)
const tasks = useBusinessList(task.state, filters, performanceApi.tasks)
usePageReady(() => loading.value || tasks.loading.value)

const canExport = computed(() => session.can('PERFORMANCE', 'EXPORT'))
const exportOpen = ref(false)
type Drawer = 'score' | 'issue' | 'person'
const activeDrawer = ref<Drawer>()
function drawerModel(drawer: Drawer) {
  return computed({
    get: () => activeDrawer.value === drawer,
    set: open => {
      if (open || activeDrawer.value === drawer) activeDrawer.value = open ? drawer : undefined
    },
  })
}
const scoreOpen = drawerModel('score')
const issueOpen = drawerModel('issue')
const personOpen = drawerModel('person')
const personId = ref<string | null>(null)
const analysis = useTemplateRef('analysis')
const selectedPerson = ref<Pick<PerformanceRow, 'userId' | 'displayName'>>()
const selectedMetric = ref<PerformanceMetric>()
const selectedMonth = ref('')

usePageReturn('performance-detail', 'performance', () => {
  if (!selectedPerson.value) return
  if (scoreOpen.value) return { id: selectedPerson.value.userId, context: [selectedMonth.value] }
  if (issueOpen.value && selectedMetric.value) {
    return { id: selectedPerson.value.userId, context: [selectedMonth.value, selectedMetric.value] }
  }
}, drawer => {
  const [month, metric] = drawer.context ?? []
  if (!isMonth(month) || (metric && !Object.hasOwn(performanceMetrics, metric))) return
  selectedPerson.value = rows.value.find(row => row.userId === drawer.id) ?? { userId: drawer.id, displayName: '' }
  selectedMonth.value = month
  selectedMetric.value = metric as PerformanceMetric | undefined
  activeDrawer.value = metric ? 'issue' : 'score'
})

function location(values: typeof defaults) {
  return { path: route.path, query: {
    month: isMonth(values.month) ? values.month : currentMonth,
    q: values.q.trim() || undefined,
    includeInactive: values.includeInactive || undefined,
    includeDeparted: values.includeDeparted || undefined,
  } }
}

function apply(values = state.draft) {
  const next = location(values)
  if (router.resolve(next).fullPath !== route.fullPath) {
    void router.replace(next)
    return
  }
  updateFilters({ month: next.query.month, q: next.query.q ?? '', includeInactive: next.query.includeInactive ?? '',
    includeDeparted: next.query.includeDeparted ?? '' })
}

function showIssues(person: PerformanceRow, metric: PerformanceMetric) {
  selectedPerson.value = person
  selectedMetric.value = metric
  selectedMonth.value = state.filters.month
  issueOpen.value = true
}

function showScore(person: PerformanceRow) {
  selectedPerson.value = person
  selectedMonth.value = state.filters.month
  scoreOpen.value = true
}

function showPerson(person: PerformancePerson) {
  personId.value = person.userId
  personOpen.value = true
}

onMounted(() => {
  if (route.query.month !== applied.month) void router.replace(location(applied))
})
</script>

<template>
  <p id="performance-top" tabindex="-1" class="muted">按当前需求与 BUG、研发任务的责任归属及统计截止日实时回算。</p>
  <PageSectionNav top-id="performance-top" label="绩效考核快速定位" :sections="sections" />
  <ListFilters @query="apply()" @reset="apply(defaults)">
    <label class="filter-field">考核月份
      <input v-model="state.draft.month" type="month" min="1000-01" max="9999-12" required @change="apply()" />
    </label>
    <label class="filter-field">姓名或账号
      <input v-model="state.draft.q" maxlength="120" placeholder="输入姓名或账号" />
    </label>
    <div class="filter-field performance-inactive">
      <label class="form-check"><input v-model="state.draft.includeInactive" type="checkbox" true-value="true"
        false-value="" />包含已停用人员</label>
      <label class="form-check"><input v-model="state.draft.includeDeparted" type="checkbox" true-value="true"
        false-value="" />包含离职人员</label>
    </div>
  </ListFilters>
  <BusinessResults class="performance-section" title="月度考核-需求与BUG维度" heading-id="performance-issue-heading"
    :total="total" :page-num="state.pageNum" :page-size="state.pageSize"
    :loading="loading" :failure="failure" @retry="load" @page="state.pageNum = $event" @size="changeSize">
    <template v-if="canExport" #actions>
      <button class="button" type="button" @click="exportOpen = true">导出需求与BUG考核</button>
    </template>
    <table class="list-table performance-table">
      <thead>
        <tr>
          <th scope="col" class="table-name">人员</th><th scope="col">分析</th>
          <th v-for="metric in performanceMetrics" :key="metric.key" scope="col" class="performance-number">{{ metric.label }}</th>
          <th scope="col" class="performance-number">考核得分</th>
          <th scope="col" class="performance-number">绩效调整</th>
          <th scope="col" class="performance-number">最终得分</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.userId">
          <td class="table-name">
            <PerformancePersonCell :person="row" @open="showPerson(row)" />
          </td>
          <td><button class="text-button" type="button" :aria-label="`${row.displayName} 绩效分析`"
            @click="analysis?.selectPerson(row)">分析</button></td>
          <td v-for="(metric, code) in performanceMetrics" :key="code" class="performance-number">
            <button v-if="row[metric.key] > 0" class="text-button performance-link" type="button"
              :aria-label="`${row.displayName} ${metric.label} ${row[metric.key]} 条`"
              @click="showIssues(row, code)">{{ row[metric.key] }}</button>
            <template v-else>0</template>
          </td>
          <td class="performance-number">
            <button class="text-button performance-link" type="button"
              :aria-label="`${row.displayName} 考核得分 ${row.score.toFixed(1)}`"
              @click="showScore(row)">{{ row.score.toFixed(1) }}</button>
          </td>
          <td class="performance-number">{{ formatAdjustmentScore(row.adjustmentScore) }}</td>
          <td class="performance-number">
            <button class="text-button performance-link performance-final" type="button"
              :aria-label="`${row.displayName} 最终得分 ${row.finalScore.toFixed(1)}`"
              @click="showScore(row)">{{ row.finalScore.toFixed(1) }}</button>
          </td>
        </tr>
      </tbody>
    </table>
  </BusinessResults>
  <PerformanceTaskTable class="performance-section" :rows="tasks.rows.value" :total="tasks.total.value" :loading="tasks.loading.value"
    :failure="tasks.failure.value" :page-num="task.state.pageNum" :page-size="task.state.pageSize"
    @retry="tasks.load" @page="task.state.pageNum = $event" @size="task.changeSize"
    @person="showPerson" @analyze="analysis?.selectPerson($event)" />
  <PerformanceAnalysisPanel ref="analysis" :month="filters.month" :future-month="filters.month > currentMonth"
    :people-filter="peopleFilter" />
  <PersonDetailDrawer v-model="personOpen" :user-id="personId" :from="route.fullPath" restoration-key="performance-person" />
  <ExportDialog v-if="canExport" v-model="exportOpen" resource="performance" :filters="filters"
    :page-num="state.pageNum" :page-size="state.pageSize" />
  <PerformanceIssueDrawer v-if="issueOpen && selectedPerson && selectedMetric" v-model="issueOpen" class="performance-drawer"
    :person="selectedPerson" :metric="selectedMetric" :month="selectedMonth" :from="route.fullPath" />
  <ScoreDetailDrawer v-if="scoreOpen && selectedPerson" v-model="scoreOpen" class="performance-drawer"
    :person="selectedPerson" :month="selectedMonth" :from="route.fullPath" />
</template>

<style scoped>
.performance-drawer { width: 960px; max-width: calc(100% - 32px); }
.performance-inactive { align-self: end; display: flex; flex-wrap: wrap; gap: 0 16px; }
.performance-inactive .form-check { min-height: 36px; }
.performance-section { margin-block-end: 16px; }
.performance-table { min-width: 980px; }
.performance-table :is(th, td) { padding-inline: 10px; }
.performance-table .table-name { width: 190px; max-width: 210px; }
.performance-number { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
.performance-link { min-height: 28px; }
.performance-final { font-weight: 700; }
</style>
