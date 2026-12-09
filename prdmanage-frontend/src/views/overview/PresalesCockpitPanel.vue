<script setup lang="ts">
import { computed } from 'vue'
import { overviewApi, type PresalesOwnerMetric, type PresalesSummaryMetric, type ProjectFilter } from '../../api/overview'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import type { EntityId } from '../../utils/decimalString'
import CockpitTrendFilters from './CockpitTrendFilters.vue'
import IssueMonthlyChart from './IssueMonthlyChart.vue'
import { cockpitPresalesMetricLink } from './navigation'
import TrendLineChart from './TrendLineChart.vue'
import { useCockpitOwnerTrends } from './useCockpitOwnerTrends'

const props = defineProps<{ project?: ProjectFilter; refreshKey: number; from: string }>()
const emit = defineEmits<{ person: [id: EntityId]; forbidden: []; invalidProject: [] }>()
const { metrics, selection, includeInactive, loading, failure, ownerIds, ownerOptions, ownerLabels,
  load, changeSelection, changeInactive } = useCockpitOwnerTrends(props, overviewApi.presalesMetrics,
  () => emit('forbidden'), () => emit('invalidProject'))

const summaryLabels: Record<PresalesSummaryMetric, string> = {
  total: '任务总数量', incomplete: '未完成数量', monthTotal: '当月任务数', monthCompleted: '当月完成数',
}
const ownerLabelsByMetric: Record<PresalesOwnerMetric, string> = {
  incompleteCount: '未完成数量', monthCompleted: '当月完成数量', yearCompleted: '当年完成数量',
}

const dailyCaption = '近 30 天未完成售前技术支持任务'
const dailyLabels = computed(() => (metrics.value?.dailySeries[0]?.points ?? [])
  .map(point => ({ label: point.date, axisLabel: point.date.slice(5) })))
const dailySeries = computed(() => (metrics.value?.dailySeries ?? []).map(line => ({
  key: line.key,
  label: ownerLabels.value.get(line.key) ?? line.label,
  values: line.points.map(point => point.incomplete),
})))
</script>

<template>
  <section class="surface overview-panel cockpit-trends" aria-label="售前技术支持 趋势分析" :aria-busy="loading">
    <header class="overview-panel-header">
      <h2 id="cockpit-presales-heading" class="overview-section-heading" tabindex="-1">售前技术支持 趋势分析</h2>
      <span v-if="metrics" class="overview-date">{{ metrics.businessDate }}</span>
    </header>
    <template v-if="metrics">
      <div class="trend-summary">
        <dl class="summary-counts">
          <div v-for="(label, key) in summaryLabels" :key="key">
            <dt>{{ label }}</dt>
            <dd><RouterLink class="count-link" :to="cockpitPresalesMetricLink(key, metrics.businessDate, project, from)"
              :aria-label="label + ' ' + metrics[key] + ' 条'">{{ metrics[key] }}</RouterLink></dd>
          </div>
        </dl>
        <div class="overview-table-scroll owner-breakdown" role="region" aria-label="责任人售前技术支持统计" tabindex="0">
          <table v-if="metrics.byOwner.length" class="overview-table">
            <colgroup><col class="owner-name"><col class="owner-incomplete"><col class="owner-completed" span="2"></colgroup>
            <thead><tr><th scope="col" class="table-name">责任人</th>
              <th v-for="(label, key) in ownerLabelsByMetric" :key="key" scope="col">{{ label }}</th></tr></thead>
            <tbody>
              <tr v-for="row in metrics.byOwner" :key="row.ownerId ?? 'unassigned'">
                <td class="table-name">
                  <button v-if="row.ownerId" type="button" class="text-button" @click="emit('person', row.ownerId)">{{ row.displayName }}</button>
                  <span v-else class="overview-owner-name">{{ row.displayName }}</span>
                  <small v-if="row.userNo">{{ row.userNo }}</small>
                </td>
                <td v-for="(label, key) in ownerLabelsByMetric" :key="key">
                  <RouterLink class="count-link" :to="cockpitPresalesMetricLink(key, metrics.businessDate, project, from, row)"
                    :aria-label="row.displayName + ' · ' + label + ' ' + row[key] + ' 条'">{{ row[key] }}</RouterLink>
                </td>
              </tr>
            </tbody>
          </table>
          <p v-else class="overview-empty">暂无相关售前技术支持统计</p>
        </div>
      </div>
      <CockpitTrendFilters label="售前趋势负责人" :selection="selection" :include-inactive="includeInactive"
        :owner-ids="ownerIds" :owner-options="ownerOptions" :owner-labels="ownerLabels"
        @selection="changeSelection" @inactive="changeInactive" />
    </template>
    <LoadFeedback v-if="loading || failure" :loading="loading" :failure="failure" @retry="load" />
    <div v-if="metrics" v-show="!failure" class="trend-charts">
      <section class="trend-chart" :aria-label="dailyCaption">
        <h3>{{ dailyCaption }}</h3>
        <p v-if="metrics.missingEndDateCount" class="trend-note">
          另有 {{ metrics.missingEndDateCount }} 条已关闭售前技术支持任务缺少结束日期，未计入回算。
        </p>
        <TrendLineChart :caption="dailyCaption" :labels="dailyLabels" :series="dailySeries" unit="条" show-latest />
      </section>
      <IssueMonthlyChart :points="metrics.monthly" caption="近 12 个月售前技术支持任务"
        mode-label="售前技术支持同比方式" empty-text="暂无售前技术支持同比数据" show-empty />
    </div>
  </section>
</template>

<style scoped src="./overview.css"></style>
<style scoped src="./cockpit-trends.css"></style>
<style scoped>
.owner-breakdown .overview-table { min-width: 450px; }
.owner-name { width: 36%; }
.owner-incomplete { width: 18%; }
.owner-completed { width: 23%; }
.count-link { color: var(--accent); text-decoration: underline; text-underline-offset: 3px; }
</style>
