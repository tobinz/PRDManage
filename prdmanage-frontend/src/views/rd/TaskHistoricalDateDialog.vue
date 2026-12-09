<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { taskApi, type TaskHistoricalDateCandidate, type TaskHistoricalDateWrite } from '../../api/rd'
import type { Page } from '../../api/system'
import ListPager from '../../components/common/ListPager.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import ModalPanel from '../../components/common/ModalPanel.vue'
import { describeError, useFormFeedback } from '../../composables/useFormFeedback'
import type { EntityId } from '../../utils/decimalString'

const open = defineModel<boolean>({ required: true })
const emit = defineEmits<{ completed: [] }>()
const { submit, pending, failure } = useFormFeedback()
const pageNum = ref(1)
const pageSize = ref(10)
const page = ref<Page<TaskHistoricalDateCandidate>>()
const selected = ref<EntityId[]>([])
const scope = ref<TaskHistoricalDateWrite['scope']>('SELECTED')
const confirmed = ref(false)
const loading = ref(false)
const loadFailure = ref('')
const resultMessage = ref('')
let request: AbortController | undefined

const checkedRows = computed(() => page.value?.items.filter(row => selected.value.includes(row.id)) ?? [])
const canSubmit = computed(() => !pending.value && !loading.value && !loadFailure.value && (
  scope.value === 'SELECTED' ? checkedRows.value.length > 0 : !!page.value?.total && confirmed.value))

async function loadCandidates() {
  request?.abort()
  const active = new AbortController()
  request = active
  loading.value = true
  selected.value = []
  confirmed.value = false
  failure.value = ''
  loadFailure.value = ''
  try {
    const latest = await taskApi.historicalDateCandidates({ pageNum: pageNum.value, pageSize: pageSize.value }, active.signal)
    if (active.signal.aborted) return
    const lastPage = Math.max(1, Math.ceil(latest.total / latest.pageSize))
    if (latest.pageNum > lastPage) {
      pageNum.value = lastPage
      await loadCandidates()
    } else {
      page.value = latest
    }
  } catch (error) {
    if (!active.signal.aborted) loadFailure.value = describeError(error)
  } finally {
    if (!active.signal.aborted) loading.value = false
  }
}

function changePage(value: number) {
  pageNum.value = value
  void loadCandidates()
}

function changeSize(value: number) {
  pageSize.value = value
  changePage(1)
}

function update() {
  if (!canSubmit.value) return
  const data: TaskHistoricalDateWrite = scope.value === 'SELECTED'
    ? { scope: 'SELECTED', items: checkedRows.value.map(({ id, version }) => ({ id, version })) }
    : { scope: 'ALL_MATCHING', confirmAll: true }
  resultMessage.value = ''
  return submit(async () => {
    const result = await taskApi.historicalDates(data)
    resultMessage.value = `已更新 ${result.updatedCount} 条，跳过 ${result.skippedCount} 条`
    emit('completed')
    await loadCandidates()
  })
}

watch(scope, () => { confirmed.value = false })
watch(open, (visible, _, onCleanup) => {
  if (!visible) return
  resultMessage.value = ''
  page.value = undefined
  scope.value = 'SELECTED'
  changePage(1)
  onCleanup(() => request?.abort())
})
</script>

<template>
  <ModalPanel v-model="open" class="task-historical-dialog" title="历史数据更新" :dismissible="!pending">
    <p class="historical-rule">将已完成、缺实际完成日期的研发任务按预计完成日期补录，并追加更新说明。候选包含关闭、归档及继承归档项目的任务。</p>
    <p v-if="resultMessage" class="historical-rule" role="status">{{ resultMessage }}</p>
    <LoadFeedback :loading="loading" :failure="loadFailure" :preserve="!!page" @retry="loadCandidates">
      <template v-if="page">
        <div v-if="page.items.length" class="table-scroll">
          <table aria-label="研发任务历史数据更新候选">
            <thead><tr>
              <th scope="col">选择</th><th scope="col">任务编号</th><th scope="col" class="table-name">任务名称</th>
              <th scope="col" class="table-name">研发项目</th><th scope="col">预计完成日期</th>
              <th scope="col">原实际完成日期</th><th scope="col">拟填实际完成日期</th>
            </tr></thead>
            <tbody><tr v-for="row in page.items" :key="row.id">
              <td><input v-model="selected" type="checkbox" :value="row.id" :aria-label="'选择 ' + row.taskNo"
                :disabled="pending || loading || scope !== 'SELECTED'" /></td>
              <td class="mono">{{ row.taskNo }}</td><td class="table-name">{{ row.name }}</td>
              <td class="table-name">{{ row.projectNo }} {{ row.projectName }}</td>
              <td>{{ row.plannedEndDate }}</td><td>{{ row.actualEndDate || '—' }}</td>
              <td>{{ row.targetActualEndDate }}</td>
            </tr></tbody>
          </table>
        </div>
        <div v-else class="load-feedback">没有符合条件的任务</div>
        <ListPager :total="page.total" :page-num="page.pageNum" :page-size="page.pageSize"
          :disabled="pending || loading" @page="changePage" @size="changeSize" />
        <fieldset v-if="page.total" class="historical-scope" :disabled="pending || loading">
          <legend>更新范围</legend>
          <label><input v-model="scope" type="radio" value="SELECTED" /> 仅本页选中（{{ checkedRows.length }} 条）</label>
          <label><input v-model="scope" type="radio" value="ALL_MATCHING" /> 全部符合条件（当前 {{ page.total }} 条）</label>
          <label v-if="scope === 'ALL_MATCHING'">
            <input v-model="confirmed" type="checkbox" /> 确认补录执行时全部符合条件的任务
          </label>
        </fieldset>
      </template>
    </LoadFeedback>
    <p v-if="failure" class="inline-error" role="alert">{{ failure }}</p>
    <template #footer>
      <button class="button" type="button" :disabled="pending" @click="loadCandidates">刷新候选</button>
      <button class="button" type="button" :disabled="pending" @click="open = false">关闭</button>
      <button class="button primary" type="button" :disabled="!canSubmit" @click="update">确认更新</button>
    </template>
  </ModalPanel>
</template>

<style scoped>
.task-historical-dialog { width: min(1040px, calc(100% - 32px)); }
.task-historical-dialog table { min-width: 810px; }
.task-historical-dialog td { white-space: nowrap; }
.task-historical-dialog td.table-name { max-width: 15rem; white-space: normal; overflow-wrap: anywhere; }
.task-historical-dialog :deep(.dialog-footer) { flex-wrap: wrap; }
.historical-rule { margin: 0 0 12px; }
.historical-scope { display: flex; flex-wrap: wrap; gap: 8px 16px; margin: 12px 0 0; }
.historical-scope label { display: inline-flex; align-items: center; gap: 6px; }
</style>
