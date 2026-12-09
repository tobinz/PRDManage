<script setup lang="ts">
import { type PerformanceTaskRow } from '../../api/performance'
import BusinessResults from '../../components/common/BusinessResults.vue'
import { formatAdjustmentScore } from '../performanceAdjustment/presentation'
import PerformancePersonCell from './PerformancePersonCell.vue'

defineProps<{ rows: PerformanceTaskRow[]; total: number; pageNum: number; pageSize: number; loading: boolean; failure: string }>()
defineEmits<{ retry: []; page: [number]; size: [number]; person: [PerformanceTaskRow]; analyze: [PerformanceTaskRow] }>()

const counts = {
  totalCount: '当月任务数',
  completedCount: '当月完成数量',
  overdueCompletedCount: '逾期完成数量',
  incompleteCount: '当月未完成数量',
  overdueIncompleteCount: '逾期未完成数量',
} as const
</script>

<template>
  <BusinessResults title="月度考核-研发任务" heading-id="performance-task-heading" :total="total"
    :page-num="pageNum" :page-size="pageSize" :loading="loading" :failure="failure"
    @retry="$emit('retry')" @page="$emit('page', $event)" @size="$emit('size', $event)">
    <table class="list-table task-performance-table">
      <thead>
        <tr>
          <th scope="col" class="table-name">人员</th>
          <th scope="col">分析</th>
          <th v-for="(label, key) in counts" :key="key" scope="col" class="number">{{ label }}</th>
          <th scope="col" class="number">考核得分</th>
          <th scope="col" class="number">绩效调整</th>
          <th scope="col" class="number">最终得分</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.userId">
          <td class="table-name"><PerformancePersonCell :person="row" @open="$emit('person', row)" /></td>
          <td><button class="text-button" type="button" :aria-label="`${row.displayName} 绩效分析`"
            @click="$emit('analyze', row)">分析</button></td>
          <td v-for="(_label, key) in counts" :key="key" class="number">{{ row[key] }}</td>
          <td class="number">{{ row.score.toFixed(1) }}</td>
          <td class="number">{{ formatAdjustmentScore(row.adjustmentScore) }}</td>
          <td class="number"><strong>{{ row.finalScore.toFixed(1) }}</strong></td>
        </tr>
      </tbody>
    </table>
  </BusinessResults>
</template>

<style scoped>
.task-performance-table { min-width: 900px; }
.table-name { width: 190px; max-width: 210px; }
.number { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
</style>
