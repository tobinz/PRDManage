<script setup lang="ts">
import { computed, reactive, ref, useId } from 'vue'
import {
  performanceAdjustmentApi, type AdjustmentBusinessModule, type BusinessHistoryMode, type BusinessHistoryQuery,
  type CandidateCategory, type WizardCandidate,
} from '../../api/performanceAdjustment'
import BusinessStatus from '../../components/common/BusinessStatus.vue'
import ListPager from '../../components/common/ListPager.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { useBusinessList } from '../../composables/useBusinessList'
import type { EntityId } from '../../utils/decimalString'
import { issueStatuses } from '../issue/presentation'
import { projectStatuses } from '../rd/presentation'
import BusinessAdjustmentsDrawer from './BusinessAdjustmentsDrawer.vue'
import { formatAdjustmentScore } from './presentation'

const props = defineProps<{ assessmentMonth: string; moduleType: AdjustmentBusinessModule; userId: EntityId }>()
defineEmits<{ business: [moduleType: AdjustmentBusinessModule, id: EntityId] }>()
const selection = defineModel<WizardCandidate | null>({ required: true })
const categories: { value: CandidateCategory; label: string }[] = [
  { value: 'OVERDUE', label: '涉及逾期扣分的事项' },
  { value: 'COMPLETED', label: '本月完成的事项' },
  { value: 'ALL', label: '全部关联事项' },
]
const availableCategories = computed(() => props.moduleType === 'ISSUE' ? categories.slice(0, 2) : categories)
const category = ref<CandidateCategory>('OVERDUE')
const draftQuery = ref('')
const q = ref('')
const state = reactive({ pageNum: 1, pageSize: 10, sort: '' })
const filters = computed(() => ({
  assessmentMonth: props.assessmentMonth, moduleType: props.moduleType, userId: props.userId,
  category: category.value, q: q.value || undefined,
}))
const { rows, total, loading, failure, load } = useBusinessList(state, filters, performanceAdjustmentApi.wizardCandidates)
const statusLabels = computed(() => props.moduleType === 'RD_PROJECT' ? projectStatuses : issueStatuses)
const radioName = useId()
const historyQuery = ref<BusinessHistoryQuery>()
const drawerOpen = ref(false)

function changeCategory(value: CandidateCategory) {
  category.value = value
  state.pageNum = 1
  selection.value = null
}

function query() {
  const term = draftQuery.value.trim()
  if (term === q.value && state.pageNum === 1) void load()
  q.value = term
  state.pageNum = 1
  selection.value = null
}

function changeSize(size: number) {
  state.pageSize = size
  state.pageNum = 1
}

function openHistory(mode: BusinessHistoryMode, item: WizardCandidate) {
  const business = { moduleType: props.moduleType, businessId: item.businessId }
  historyQuery.value = mode === 'HISTORICAL' ? { ...business, mode } : {
    ...business, mode, assessmentMonth: props.assessmentMonth, userId: props.userId,
  }
  drawerOpen.value = true
}
</script>

<template>
  <div class="wizard-candidates">
    <fieldset class="candidate-categories">
      <legend>关联事项</legend>
      <label v-for="item in availableCategories" :key="item.value">
        <input type="radio" :name="radioName + '-category'" :checked="category === item.value" @change="changeCategory(item.value)" />
        {{ item.label }}
      </label>
    </fieldset>
    <div class="candidate-search">
      <label class="form-field">事项名称或编号
        <input v-model="draftQuery" maxlength="120" @keydown.enter.prevent="query" />
      </label>
      <button type="button" class="button" @click="query">查询</button>
    </div>
    <p v-if="selection" class="muted candidate-selection">已选：{{ selection.businessNo }} · {{ selection.businessName }}</p>
    <LoadFeedback :loading="loading" :failure="failure" preserve @retry="load">
      <div v-if="rows.length" class="table-scroll">
        <table class="list-table wizard-candidate-table" aria-label="人员关联事项">
          <thead><tr>
            <th scope="col" class="candidate-radio">选择</th><th scope="col" class="table-name">业务事项</th>
            <th scope="col" class="table-name candidate-owners">责任人</th><th scope="col" class="table-date">申请日期</th>
            <th scope="col">状态</th><th scope="col" class="table-date">要求完成日期</th>
            <th scope="col" class="table-date">预计完成日期</th><th scope="col" class="table-date">实际完成日期</th>
            <th scope="col" class="adjustment-score">逾期扣分</th><th scope="col" class="adjustment-score">历史绩效调整</th>
            <th scope="col" class="adjustment-score">当月绩效调整</th>
          </tr></thead>
          <tbody><tr v-for="row in rows" :key="row.businessId">
            <td>
              <input type="radio" :name="radioName + '-business'" :checked="selection?.businessId === row.businessId"
                :aria-label="'选择 ' + row.businessNo" :disabled="loading" @change="selection = row" />
            </td>
            <td class="table-name">
              <button class="text-button" type="button" :disabled="loading" @click="$emit('business', moduleType, row.businessId)">
                {{ row.businessName }}
              </button>
              <small class="mono muted business-number">{{ row.businessNo }}</small>
            </td>
            <td class="table-name candidate-owners">{{ row.ownerNames.join('、') || '—' }}</td>
            <td class="table-date">{{ row.proposedOn ?? '—' }}</td>
            <td><BusinessStatus :status="row.status" :labels="statusLabels" /></td>
            <td class="table-date">{{ row.requiredCompletionDate ?? '—' }}</td>
            <td class="table-date">{{ row.expectedCompletionDate ?? '—' }}</td>
            <td class="table-date">{{ row.actualCompletionDate ?? '—' }}</td>
            <td class="adjustment-score">{{ row.performanceDeduction.toFixed(1) }}</td>
            <td class="adjustment-score">
              <button v-if="row.historicalAdjustmentCount > 0" class="text-button" type="button" :disabled="loading"
                @click="openHistory('HISTORICAL', row)">{{ formatAdjustmentScore(row.historicalAdjustmentScore) }}</button>
              <template v-else>0.0</template>
            </td>
            <td class="adjustment-score">
              <button v-if="row.currentMonthAdjustmentId" class="text-button" type="button" :disabled="loading"
                @click="openHistory('CURRENT_MONTH', row)">{{ formatAdjustmentScore(row.currentMonthAdjustmentScore) }}</button>
              <template v-else>0.0</template>
            </td>
          </tr></tbody>
        </table>
      </div>
      <p v-else class="load-feedback">没有符合条件的关联事项</p>
      <ListPager :total="total" :page-num="state.pageNum" :page-size="state.pageSize" :disabled="loading"
        @page="state.pageNum = $event" @size="changeSize" />
    </LoadFeedback>
    <BusinessAdjustmentsDrawer v-if="drawerOpen && historyQuery" v-model="drawerOpen" :query="historyQuery" />
  </div>
</template>

<style scoped>
.candidate-categories { display: flex; flex-wrap: wrap; margin: 0 0 12px; padding: 0; border: 0; gap: 8px 16px; }
.candidate-categories legend { margin-bottom: 6px; font-weight: 550; }
.candidate-categories label { display: inline-flex; align-items: center; gap: 5px; }
.candidate-search { display: flex; flex-wrap: wrap; align-items: end; gap: 8px; margin-bottom: 12px; }
.candidate-selection { margin-bottom: 8px; overflow-wrap: anywhere; }
.wizard-candidate-table { min-width: 1180px; }
.wizard-candidate-table :is(th, td) { padding: 8px 10px; }
.wizard-candidate-table :is(th, td).table-name { width: 200px; min-width: 120px; max-width: 200px; }
.wizard-candidate-table :is(th, td).candidate-owners { width: 135px; min-width: 96px; max-width: 135px; }
.candidate-radio { width: 50px; }
.business-number { display: block; margin-top: 2px; }
.adjustment-score { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
</style>
