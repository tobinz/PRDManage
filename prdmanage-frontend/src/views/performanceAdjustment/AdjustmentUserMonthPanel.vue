<script setup lang="ts">
import { onScopeDispose, ref, shallowRef, watch } from 'vue'
import {
  performanceAdjustmentApi, type AdjustmentBusinessModule, type UserMonthAdjustments, type UserMonthQuery,
} from '../../api/performanceAdjustment'
import ListPager from '../../components/common/ListPager.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import { describeError } from '../../composables/useFormFeedback'
import type { EntityId } from '../../utils/decimalString'
import { adjustmentBusinessLabel, adjustmentModuleLabels, formatAdjustmentScore } from './presentation'

const props = defineProps<UserMonthQuery>()
defineEmits<{ business: [moduleType: AdjustmentBusinessModule, id: EntityId] }>()
const data = shallowRef<UserMonthAdjustments>()
const loading = ref(false)
const failure = ref('')
const pageNum = ref(1)
const pageSize = ref(10)
let sequence = 0

async function load() {
  const request = ++sequence
  loading.value = true
  failure.value = ''
  try {
    const result = await performanceAdjustmentApi.userMonth({
      assessmentMonth: props.assessmentMonth, userId: props.userId,
      pageNum: pageNum.value, pageSize: pageSize.value,
    })
    if (request === sequence) data.value = result
  } catch (error) {
    if (request === sequence) failure.value = describeError(error)
  } finally {
    if (request === sequence) loading.value = false
  }
}

function changeSize(size: number) {
  pageNum.value = 1
  pageSize.value = size
}

watch([pageNum, pageSize], load, { immediate: true })
onScopeDispose(() => { sequence++ })
</script>

<template>
  <section class="month-adjustments" aria-label="当月绩效调整">
    <h3>当月绩效调整</h3>
    <LoadFeedback :loading="loading" :failure="failure" preserve @retry="load">
      <template v-if="data">
        <p class="month-adjustment-total">整月共 {{ data.totalCount }} 笔，调整分值合计
          <strong>{{ formatAdjustmentScore(data.totalAdjustmentScore) }}</strong>
        </p>
        <div v-if="data.page.items.length" class="table-scroll">
          <table class="list-table month-adjustment-table" aria-label="当月绩效调整明细">
            <thead><tr>
              <th scope="col">考核模块</th><th scope="col" class="table-name">业务事项</th>
              <th scope="col" class="adjustment-score">调整分值</th><th scope="col" class="table-note">调整说明</th>
              <th scope="col" class="table-name adjustment-person">调整人</th><th scope="col">调整日期</th>
            </tr></thead>
            <tbody><tr v-for="row in data.page.items" :key="row.id">
              <td>{{ adjustmentModuleLabels[row.moduleType] }}</td>
              <td class="table-name">
                <button v-if="row.businessReadable && row.businessId && row.moduleType !== 'OTHER'" class="text-button"
                  type="button" @click="$emit('business', row.moduleType, row.businessId)">{{ adjustmentBusinessLabel(row) }}</button>
                <template v-else>{{ adjustmentBusinessLabel(row) }}</template>
              </td>
              <td class="adjustment-score">{{ formatAdjustmentScore(row.adjustmentScore) }}</td>
              <td class="table-note">{{ row.description }}</td>
              <td class="table-name adjustment-person">{{ row.adjustedByName }}</td>
              <td class="table-date">{{ row.adjustedOn }}</td>
            </tr></tbody>
          </table>
        </div>
        <p v-else class="load-feedback">当月暂无绩效调整记录</p>
        <ListPager :total="data.page.total" :page-num="data.page.pageNum" :page-size="data.page.pageSize"
          :disabled="loading" @page="pageNum = $event" @size="changeSize" />
      </template>
    </LoadFeedback>
  </section>
</template>

<style scoped>
.month-adjustments { margin-top: 18px; }
.month-adjustments h3 { margin: 0 0 8px; font-size: 14px; }
.month-adjustment-total { margin-bottom: 8px; }
.month-adjustment-table { min-width: 760px; }
.month-adjustment-table .table-name { width: 220px; min-width: 100px; max-width: 220px; }
.month-adjustment-table .adjustment-person { width: 120px; min-width: 90px; max-width: 120px; }
.table-note { width: 240px; max-width: 240px; white-space: normal; overflow-wrap: anywhere; }
.adjustment-score { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
</style>
