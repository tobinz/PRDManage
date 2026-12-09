<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, shallowRef } from 'vue'
import { performanceAdjustmentApi, type BusinessAdjustmentHistory, type BusinessHistoryQuery } from '../../api/performanceAdjustment'
import DetailsDrawer from '../../components/common/DetailsDrawer.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { describeError } from '../../composables/useFormFeedback'
import { adjustmentMonthInput, formatAdjustmentScore } from './presentation'

const props = defineProps<{ query: BusinessHistoryQuery }>()
const open = defineModel<boolean>({ required: true })
const history = shallowRef<BusinessAdjustmentHistory>()
const loading = ref(false)
const failure = ref('')
const historical = computed(() => props.query.mode === 'HISTORICAL')
let active = true

async function load() {
  loading.value = true
  failure.value = ''
  try {
    const result = await performanceAdjustmentApi.businessHistory(props.query)
    if (active) history.value = result
  } catch (error) {
    if (active) failure.value = describeError(error)
  } finally {
    if (active) loading.value = false
  }
}

onMounted(load)
onScopeDispose(() => { active = false })
</script>

<template>
  <DetailsDrawer v-model="open" class="business-adjustments-drawer" :title="historical ? '历史绩效调整记录' : '当月绩效调整情况'">
    <LoadFeedback :loading="loading" :failure="failure" @retry="load">
      <template v-if="history">
        <p class="business-context"><strong>{{ history.businessName }}</strong> · {{ history.businessNo }}</p>
        <p class="muted adjustment-summary">共 {{ history.totalCount }} 笔，调整分值合计 {{ formatAdjustmentScore(history.totalScore) }}</p>
        <p v-if="historical && history.hiddenCount" class="muted adjustment-summary">
          另有 {{ history.hiddenCount }} 笔其他范围人员的调整记录未展开
        </p>
        <div v-if="history.items.length" class="table-scroll">
          <table class="list-table business-adjustment-table">
            <thead><tr>
              <th scope="col">考核月份</th><th scope="col" class="table-name">考核人员</th>
              <th scope="col" class="adjustment-score">调整分值</th><th scope="col" class="table-note">调整说明</th>
              <th scope="col" class="table-name">调整人</th><th scope="col">调整日期</th>
            </tr></thead>
            <tbody><tr v-for="row in history.items" :key="row.id">
              <td class="table-date">{{ adjustmentMonthInput(row.assessmentMonth) }}</td>
              <td class="table-name">{{ row.userName }}</td>
              <td class="adjustment-score">{{ formatAdjustmentScore(row.adjustmentScore) }}</td>
              <td class="table-note">{{ row.description }}</td>
              <td class="table-name">{{ row.adjustedByName }}</td>
              <td class="table-date">{{ row.adjustedOn }}</td>
            </tr></tbody>
          </table>
        </div>
        <p v-else class="load-feedback">{{ history.hiddenCount ? '暂无可展开的调整记录' : '暂无绩效调整记录' }}</p>
      </template>
    </LoadFeedback>
  </DetailsDrawer>
</template>

<style scoped>
.business-adjustments-drawer { width: min(890px, calc(100% - 32px)); }
.business-context { overflow-wrap: anywhere; }
.adjustment-summary { margin-block: 8px; }
.business-adjustment-table { min-width: 700px; }
.business-adjustment-table .table-name { width: 120px; min-width: 90px; max-width: 120px; }
.table-note { width: 240px; max-width: 240px; white-space: normal; overflow-wrap: anywhere; }
.adjustment-score { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
</style>
