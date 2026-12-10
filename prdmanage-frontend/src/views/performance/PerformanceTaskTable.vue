<script setup lang="ts">
import { performanceTaskMetrics, type PerformanceTaskMetric, type PerformanceTaskRow } from '../../api/performance'
import BusinessResults from '../../components/common/BusinessResults.vue'
import { formatAdjustmentScore } from '../performanceAdjustment/presentation'
import PerformancePersonCell from './PerformancePersonCell.vue'

defineProps<{ rows: PerformanceTaskRow[]; total: number; pageNum: number; pageSize: number; loading: boolean;
  failure: string; canViewTasks: boolean; canViewAdjustments: boolean }>()
defineEmits<{ retry: []; page: [number]; size: [number]; person: [PerformanceTaskRow]; analyze: [PerformanceTaskRow];
  metric: [PerformanceTaskRow, PerformanceTaskMetric]; score: [PerformanceTaskRow];
  adjustment: [PerformanceTaskRow, MouseEvent] }>()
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
          <th v-for="metric in performanceTaskMetrics" :key="metric.key" scope="col" class="number">{{ metric.label }}</th>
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
          <td v-for="(metric, code) in performanceTaskMetrics" :key="code" class="number">
            <button v-if="canViewTasks && row[metric.key] > 0" type="button" class="text-button metric-link"
              :aria-label="`${row.displayName} ${metric.label} ${row[metric.key]} 条`"
              @click="$emit('metric', row, code)">{{ row[metric.key] }}</button>
            <template v-else>{{ row[metric.key] }}</template>
          </td>
          <td class="number">
            <button class="text-button metric-link" type="button"
              :aria-label="`${row.displayName} 考核得分 ${row.score.toFixed(1)}`"
              @click="$emit('score', row)">{{ row.score.toFixed(1) }}</button>
          </td>
          <td class="number">
            <button v-if="canViewAdjustments && row.adjustmentScore !== 0" class="text-button metric-link" type="button"
              :aria-label="`${row.displayName} 绩效调整 ${formatAdjustmentScore(row.adjustmentScore)} 分`"
              @click="$emit('adjustment', row, $event)">{{ formatAdjustmentScore(row.adjustmentScore) }}</button>
            <template v-else>{{ formatAdjustmentScore(row.adjustmentScore) }}</template>
          </td>
          <td class="number">
            <button class="text-button metric-link" type="button"
              :aria-label="`${row.displayName} 最终得分 ${row.finalScore.toFixed(1)}`"
              @click="$emit('score', row)"><strong>{{ row.finalScore.toFixed(1) }}</strong></button>
          </td>
        </tr>
      </tbody>
    </table>
  </BusinessResults>
</template>

<style scoped>
.task-performance-table { min-width: 900px; }
.table-name { width: 190px; max-width: 210px; }
.number { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
.metric-link { min-height: 28px; }
</style>
