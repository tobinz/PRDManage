<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref } from 'vue'
import { issueApi, type HistoricalDateCandidate, type HistoricalScope, type HistoricalStatusWrite } from '../../api/issue'
import type { Page } from '../../api/system'
import BusinessStatus from '../../components/common/BusinessStatus.vue'
import FormField from '../../components/common/FormField.vue'
import ListPager from '../../components/common/ListPager.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { describeError, useFormFeedback } from '../../composables/useFormFeedback'
import { useNotice } from '../../composables/useNotice'
import type { EntityId } from '../../utils/decimalString'
import { issueStatuses } from './presentation'

const emit = defineEmits<{ completed: [] }>()
const { notify } = useNotice()
const { submit, pending, failure, fields } = useFormFeedback()
const cutoffDate = ref('')
const scope = ref<HistoricalScope>('SELECTED')
const pageNum = ref(1)
const pageSize = ref(10)
const candidates = ref<Page<HistoricalDateCandidate>>()
const selected = ref<EntityId[]>([])
const loading = ref(false)
const loadFailure = ref('')
let sequence = 0

const checkedRows = computed(() =>
  candidates.value?.items.filter(row => selected.value.includes(row.id)) ?? [])
const canSubmit = computed(() =>
  !loading.value && !loadFailure.value && !!cutoffDate.value && (scope.value === 'SELECTED'
    ? checkedRows.value.length > 0 : !!candidates.value?.total))

function resetFeedback() {
  selected.value = []
  loadFailure.value = ''
  failure.value = ''
  fields.value = {}
}

async function loadCandidates() {
  resetFeedback()
  const request = ++sequence
  loading.value = true
  try {
    const result = await issueApi.historicalDateCandidates({
      cutoffDate: cutoffDate.value || undefined, pageNum: pageNum.value, pageSize: pageSize.value,
    })
    if (request !== sequence) return
    cutoffDate.value = result.cutoffDate
    candidates.value = result.page
  } catch (error) {
    if (request === sequence) loadFailure.value = describeError(error)
  } finally {
    if (request === sequence) loading.value = false
  }
}

function changeCutoff(value: string) {
  cutoffDate.value = value
  pageNum.value = 1
  sequence++
  candidates.value = undefined
  loading.value = false
  resetFeedback()
}

function changePage(page: number) {
  pageNum.value = page
  void loadCandidates()
}

function changeSize(size: number) {
  pageSize.value = size
  changePage(1)
}

function update() {
  if (!canSubmit.value) return
  const date = cutoffDate.value
  const data: HistoricalStatusWrite = scope.value === 'SELECTED'
    ? { cutoffDate: date, scope: 'SELECTED', items: checkedRows.value.map(({ id, version }) => ({ id, version })) }
    : { cutoffDate: date, scope: 'ALL_MATCHING' }
  return submit(async () => {
    const result = await issueApi.historicalDates(data)
    notify(`已更新 ${result.updatedCount} 条，跳过 ${result.skippedCount} 条`)
    emit('completed')
  })
}

onMounted(loadCandidates)
onScopeDispose(() => { sequence++ })
defineExpose({ pending, canSubmit, update })
</script>

<template>
  <div class="historical-date-panel">
    <div class="historical-rule">
      <div>实际完成日期缺失时，依次取预计完成日期、要求完成日期、归档日期、申请日期。</div>
      <div>预计完成日期缺失时，依次取实际完成日期、要求完成日期、归档日期、申请日期。</div>
    </div>
    <form class="historical-filters" @submit.prevent="changePage(1)">
      <FormField label="更新截止日期" :error="fields.cutoffDate" required v-slot="{ id, descriptionId }">
        <input :id="id" :value="cutoffDate" type="date" min="1000-01-01" max="9999-12-31"
          required :disabled="pending" :aria-describedby="descriptionId"
          @input="changeCutoff(($event.target as HTMLInputElement).value)" />
      </FormField>
      <button class="button" type="submit" :disabled="pending || !cutoffDate">查询</button>
    </form>
    <p v-if="!loading && !loadFailure && !candidates" class="historical-query-hint">选择截止日期后查询候选记录。</p>
    <LoadFeedback :loading="loading" :failure="loadFailure" :preserve="!!candidates" @retry="loadCandidates">
      <template v-if="candidates">
        <div v-if="candidates.items.length" class="table-scroll">
          <table aria-label="历史日期更新候选">
            <thead>
              <tr>
                <th scope="col">选择</th><th scope="col">编号</th><th scope="col" class="table-name">标题</th>
                <th scope="col">状态</th><th scope="col">申请日期</th><th scope="col">归档日期</th>
                <th scope="col">要求完成日期</th><th scope="col">原预计完成日期</th><th scope="col">拟更新预计完成日期</th>
                <th scope="col">原实际完成日期</th><th scope="col">拟更新实际完成日期</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in candidates.items" :key="row.id">
                <td><input v-model="selected" :value="row.id" type="checkbox"
                  :disabled="pending || loading || scope !== 'SELECTED'" :aria-label="'选择 ' + row.issueNo" /></td>
                <td class="mono">{{ row.issueNo }}</td>
                <td class="table-name"><span class="historical-title">{{ row.title }}</span></td>
                <td><BusinessStatus :status="row.status" :labels="issueStatuses" /></td>
                <td>{{ row.proposedOn }}</td><td>{{ row.closedOn || '—' }}</td>
                <td>{{ row.requiredCompletionDate || '—' }}</td><td>{{ row.expectedCompletionDate || '—' }}</td>
                <td>
                  {{ row.expectedDateSource ? row.targetExpectedCompletionDate : '—' }}
                  <small v-if="row.expectedDateSource" class="date-source">取自{{ row.expectedDateSource }}</small>
                </td>
                <td>{{ row.actualCompletionDate || '—' }}</td>
                <td>
                  {{ row.actualDateSource ? row.targetActualCompletionDate : '—' }}
                  <small v-if="row.actualDateSource" class="date-source">取自{{ row.actualDateSource }}</small>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="load-feedback">没有符合条件的记录</div>
        <ListPager :total="candidates.total" :page-num="candidates.pageNum" :page-size="candidates.pageSize"
          :disabled="pending || loading" @page="changePage" @size="changeSize" />
        <fieldset class="historical-scope" :disabled="pending || loading || !candidates.total">
          <legend>更新范围</legend>
          <label><input v-model="scope" type="radio" value="SELECTED" /> 仅更新本页已勾选记录（{{ checkedRows.length }} 条）</label>
          <label><input v-model="scope" type="radio" value="ALL_MATCHING" /> 更新当前截止日期下全部符合条件记录（共 {{ candidates.total }} 条）</label>
        </fieldset>
      </template>
    </LoadFeedback>
    <p v-if="failure" class="inline-error historical-failure" role="alert">{{ failure }}</p>
  </div>
</template>

<style scoped>
.historical-date-panel table { min-width: 1120px; }
.historical-date-panel td { white-space: nowrap; }
.date-source { display: block; color: var(--muted); }
</style>
