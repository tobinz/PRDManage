<script setup lang="ts">
import { ElPopover } from 'element-plus'
import 'element-plus/es/components/popover/style/css'
import { onMounted, onUnmounted, ref } from 'vue'
import { overviewApi, type IssueMetric, type ProjectFilter } from '../../api/overview'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import type { EntityId } from '../../utils/decimalString'
import CockpitTrendFilters from './CockpitTrendFilters.vue'
import IssueMonthlyChart from './IssueMonthlyChart.vue'
import IssueOverdueChart from './IssueOverdueChart.vue'
import { cockpitIssueMetricLink } from './navigation'
import { useCockpitOwnerTrends } from './useCockpitOwnerTrends'

const props = defineProps<{ project?: ProjectFilter; from: string; refreshKey: number }>()
const emit = defineEmits<{ person: [id: EntityId]; forbidden: []; invalidProject: [] }>()
const { metrics, selection, includeInactive, loading, failure, ownerIds, ownerOptions, ownerLabels,
  load, changeSelection, changeInactive } = useCockpitOwnerTrends(props, overviewApi.issueMetrics,
  () => emit('forbidden'), () => emit('invalidProject'))

const columns: { key: IssueMetric; label: string; columnClass: string }[] = [
  { key: 'overdue', label: '逾期工单数', columnClass: 'owner-overdue' },
  { key: 'superOverdue', label: '超级预警', columnClass: 'owner-super' },
  { key: 'monthCompleted', label: '当月完成数量', columnClass: 'owner-completed' },
  { key: 'unresolvedCount', label: '未解决数量', columnClass: 'owner-open' },
  { key: 'unresolvedOverdueCount', label: '逾期未解决数量', columnClass: 'owner-unresolved-overdue' },
  { key: 'openCount', label: '未关闭数量', columnClass: 'owner-open' },
]

const openRule = ref<IssueMetric>()

function setRuleVisibility(key: IssueMetric, visible: boolean) {
  if (visible) openRule.value = key
  else if (openRule.value === key) openRule.value = undefined
}

function closeRuleOnEscape(event: KeyboardEvent) {
  if (event.key === 'Escape') openRule.value = undefined
}

function ruleText(key: IssueMetric, days: number) {
  const rules: Record<IssueMetric, string> = {
    overdue: '当前状态尚未关闭（未分派、处理中、已解决），且预计完成日期早于当前业务日期的工单数量（未填写预计完成日期的不计入）。',
    superOverdue: `在逾期未关闭工单（未分派、处理中、已解决）中，逾期天数（当前业务日期 − 预计完成日期）超过 ${days} 天的工单数量（等于 ${days} 天仍为普通逾期）。`,
    monthCompleted: '当前状态为已解决或已关闭，且完成日期（依次取实际完成日期、解决日期、关闭日期）在当月 1 日至当前业务日期之间的工单数量。',
    unresolvedCount: '当前状态还未解决（未分派、处理中）的工单数量。',
    unresolvedOverdueCount: '当前状态还未解决（未分派、处理中），且预计完成日期早于当前业务日期的工单数量（未填写预计完成日期的不计入）。',
    openCount: '当前状态尚未关闭（未分派、处理中、已解决）的工单数量。',
  }
  return rules[key]
}

onMounted(() => window.addEventListener('keydown', closeRuleOnEscape))
onUnmounted(() => window.removeEventListener('keydown', closeRuleOnEscape))
</script>

<template>
  <section class="surface overview-panel cockpit-trends" aria-label="需求与 Bug 逾期与趋势" :aria-busy="loading">
    <header class="overview-panel-header">
      <h2 id="cockpit-issue-heading" class="overview-section-heading" tabindex="-1">需求与 Bug 逾期与趋势</h2>
      <span v-if="metrics" class="overview-date">{{ metrics.businessDate }}</span>
    </header>
    <template v-if="metrics">
      <div class="trend-summary">
        <dl class="summary-counts">
          <div v-for="column in columns" :key="column.key">
            <dt>
              <span class="rule-label">
                <span>{{ column.label }}</span>
                <ElPopover trigger="click" placement="top" :width="280" :title="column.label" popper-class="issue-rule-popper"
                  :visible="openRule === column.key" :content="ruleText(column.key, metrics.superOverdueDays)"
                  @update:visible="setRuleVisibility(column.key, $event)">
                  <template #reference>
                    <button type="button" class="rule-help" :aria-label="column.label + '计算规则'"
                      :aria-expanded="openRule === column.key">?</button>
                  </template>
                </ElPopover>
              </span>
              <small v-if="column.key === 'superOverdue'">逾期超过 {{ metrics.superOverdueDays }} 天</small>
            </dt>
            <dd>
              <RouterLink v-if="metrics[column.key] > 0" class="issue-count-link" :class="{ late: column.key === 'superOverdue' }"
                :to="cockpitIssueMetricLink(column.key, metrics.businessDate, project, from)"
                :aria-label="column.label + ' ' + metrics[column.key] + ' 条'">{{ metrics[column.key] }}</RouterLink>
              <template v-else>{{ metrics[column.key] }}</template>
            </dd>
          </div>
        </dl>
        <div class="overview-table-scroll owner-breakdown" role="region" aria-label="责任人工单统计" tabindex="0">
          <table v-if="metrics.byOwner.length" class="overview-table">
            <colgroup><col class="owner-name"><col v-for="column in columns" :key="column.key" :class="column.columnClass"></colgroup>
            <thead><tr><th scope="col" class="table-name">责任人</th>
              <th v-for="column in columns" :key="column.key" scope="col">{{ column.label }}</th></tr></thead>
            <tbody>
              <tr v-for="row in metrics.byOwner" :key="row.ownerId ?? 'unassigned'">
                <td class="table-name">
                  <button v-if="row.ownerId" type="button" class="text-button" @click="emit('person', row.ownerId)">{{ row.displayName }}</button>
                  <span v-else class="overview-owner-name">{{ row.displayName }}</span>
                  <small v-if="row.userNo">{{ row.userNo }}</small></td>
                <td v-for="column in columns" :key="column.key">
                  <RouterLink v-if="row[column.key] > 0" class="issue-count-link" :class="{ late: column.key === 'superOverdue' }"
                    :to="cockpitIssueMetricLink(column.key, metrics.businessDate, project, from, row)"
                    :aria-label="row.displayName + ' · ' + column.label + ' ' + row[column.key] + ' 条'">{{ row[column.key] }}</RouterLink>
                  <template v-else>{{ row[column.key] }}</template>
                </td>
              </tr>
            </tbody>
          </table>
          <p v-else class="overview-empty">暂无相关工单统计</p>
        </div>
      </div>
      <CockpitTrendFilters label="工单趋势负责人" :selection="selection" :include-inactive="includeInactive"
        :owner-ids="ownerIds" :owner-options="ownerOptions" :owner-labels="ownerLabels"
        @selection="changeSelection" @inactive="changeInactive" />
    </template>

    <LoadFeedback v-if="loading || failure" :loading="loading" :failure="failure" @retry="load" />
    <div v-if="metrics" v-show="!failure" class="trend-charts">
      <IssueOverdueChart :daily-series="metrics.dailySeries" :owner-labels="ownerLabels"
        :missing-end-date-count="metrics.missingEndDateCount" />
      <IssueMonthlyChart :points="metrics.monthly" />
    </div>
  </section>
</template>

<style scoped src="./overview.css"></style>
<style scoped src="./cockpit-trends.css"></style>
<style scoped>
.owner-breakdown .overview-table { min-width: 720px; }
.owner-name { width: 19%; }
.owner-overdue { width: 12%; }
.owner-super { width: 11%; }
.owner-completed { width: 15%; }
.owner-open { width: 13%; }
.owner-unresolved-overdue { width: 17%; }
.rule-label { display: flex; align-items: baseline; gap: 4px; }
.rule-help {
  flex: none; width: 22px; height: 22px; padding: 0; border: 1px solid var(--accent); border-radius: 50%;
  background: var(--surface); color: var(--accent); font: inherit; font-size: 12px; cursor: pointer;
}
.rule-help:hover, .rule-help[aria-expanded=true] { background: var(--hover); }
.rule-help:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
:global(.issue-rule-popper) {
  --el-bg-color-overlay: var(--surface);
  --el-text-color-primary: var(--text);
  --el-text-color-regular: var(--text);
  --el-border-color-light: var(--border);
  --el-border-color-lighter: var(--border);
}
.issue-count-link { color: var(--accent); text-decoration: underline; text-underline-offset: 3px; }
.issue-count-link.late { color: var(--danger); }
</style>
