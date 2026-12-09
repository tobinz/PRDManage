<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import {
  performanceAdjustmentApi, type AdjustmentModuleType, type AdjustmentQuery,
} from '../../api/performanceAdjustment'
import BusinessResults from '../../components/common/BusinessResults.vue'
import BusinessSelect from '../../components/common/BusinessSelect.vue'
import ListFilters from '../../components/common/ListFilters.vue'
import ModalPanel from '../../components/common/ModalPanel.vue'
import PersonDetailDrawer from '../../components/common/PersonDetailDrawer.vue'
import PersonSelect from '../../components/common/PersonSelect.vue'
import { useBusinessList } from '../../composables/useBusinessList'
import { useListState } from '../../composables/useListState'
import { useSessionStore } from '../../stores/session'
import IssueOverviewDrawer from '../issue/IssueOverviewDrawer.vue'
import PresalesOverviewDrawer from '../presales/PresalesOverviewDrawer.vue'
import RdProjectDrawer from '../rd/RdProjectDrawer.vue'
import {
  adjustmentBusinessLabel, adjustmentModuleLabels, compactAdjustmentMonth, formatAdjustmentScore,
  useAdjustmentDrawers, useAdjustmentRemoval,
} from './presentation'

const route = useRoute()
const session = useSessionStore()
const { state, query, reset, changeSize } = useListState('performance-adjustments', {
  assessmentMonth: '', moduleType: '', userId: '', q: '',
})
const userFilter = computed({
  get: () => state.draft.userId || null,
  set: value => { state.draft.userId = value ?? '' },
})
const filters = computed<AdjustmentQuery>(() => ({
  assessmentMonth: compactAdjustmentMonth(state.filters.assessmentMonth) || undefined,
  moduleType: (state.filters.moduleType || undefined) as AdjustmentModuleType | undefined,
  userId: state.filters.userId || undefined,
  q: state.filters.q.trim() || undefined,
}))
const { rows, total, loading, failure, load } = useBusinessList(state, filters, performanceAdjustmentApi.list)
const { ids, open, showPerson, showBusiness } = useAdjustmentDrawers()
const { row: deleting, open: deleteOpen, pending: deletingBusy, failure: deleteFailure,
  ask: askToDelete, confirm: confirmDelete } = useAdjustmentRemoval(load)
</script>

<template>
  <div v-if="session.can('PERFORMANCE_ADJUSTMENT', 'CREATE')" class="actions page-actions">
    <RouterLink class="button primary" :to="{ name: 'performance-adjustment-new', query: { from: route.fullPath } }">
      新建绩效调整
    </RouterLink>
  </div>
  <ListFilters @query="query" @reset="reset">
    <label class="filter-field">考核月份
      <input v-model="state.draft.assessmentMonth" type="month" min="1000-01" max="9999-12" />
    </label>
    <label class="filter-field">考核模块
      <BusinessSelect v-model="state.draft.moduleType" :choices="adjustmentModuleLabels" placeholder="全部模块" />
    </label>
    <label class="filter-field" for="adjustment-user-filter">责任人
      <PersonSelect id="adjustment-user-filter" v-model="userFilter" include-inactive />
    </label>
    <label class="filter-field">关键词
      <input v-model="state.draft.q" placeholder="业务名称、编号或调整说明" maxlength="120" />
    </label>
  </ListFilters>
  <BusinessResults title="绩效调整清单" :total="total" :page-num="state.pageNum" :page-size="state.pageSize"
    :loading="loading" :failure="failure" @retry="load" @page="state.pageNum = $event" @size="changeSize">
    <table class="list-table adjustment-table">
      <thead><tr>
        <th scope="col">考核月份</th><th scope="col" class="table-name person-name">责任人</th>
        <th scope="col">考核模块</th><th scope="col" class="table-name business-name">业务名称</th>
        <th scope="col" class="score">绩效扣分</th><th scope="col" class="score">调整分值</th>
        <th scope="col" class="score">调整后得分</th><th scope="col" class="table-name person-name">调整人</th>
        <th scope="col">调整日期</th><th scope="col">操作</th>
      </tr></thead>
      <tbody>
        <tr v-for="row in rows" :key="row.id">
          <td class="mono">{{ row.assessmentMonth }}</td>
          <td class="table-name person-name">
            <button class="text-button" type="button" @click="showPerson(row.userId)">{{ row.userName }}</button>
          </td>
          <td>{{ adjustmentModuleLabels[row.moduleType] }}</td>
          <td class="table-name business-name">
            <button v-if="row.businessReadable && row.businessId && row.moduleType !== 'OTHER'"
              class="text-button" type="button" @click="showBusiness(row)">{{ adjustmentBusinessLabel(row) }}</button>
            <template v-else>{{ adjustmentBusinessLabel(row) }}</template>
          </td>
          <td class="score">{{ row.performanceDeduction.toFixed(1) }}</td>
          <td class="score">{{ formatAdjustmentScore(row.adjustmentScore) }}</td>
          <td class="score">{{ row.scoreAfterAdjustment.toFixed(1) }}</td>
          <td class="table-name person-name">
            <button class="text-button" type="button" @click="showPerson(row.adjustedBy)">{{ row.adjustedByName }}</button>
          </td>
          <td class="table-date mono">{{ row.adjustedOn }}</td>
          <td><div class="actions row-actions">
            <RouterLink class="text-button" :to="{ name: 'performance-adjustment-detail', params: { id: row.id }, query: { from: route.fullPath } }">
              详情
            </RouterLink>
            <RouterLink v-if="session.can('PERFORMANCE_ADJUSTMENT', 'EDIT')" class="text-button"
              :to="{ name: 'performance-adjustment-edit', params: { id: row.id }, query: { from: route.fullPath } }">编辑</RouterLink>
            <button v-if="session.can('PERFORMANCE_ADJUSTMENT', 'DELETE')" class="text-button danger" type="button"
              @click="askToDelete(row)">删除</button>
          </div></td>
        </tr>
      </tbody>
    </table>
  </BusinessResults>
  <PersonDetailDrawer v-model="open.person" :user-id="ids.person" :from="route.fullPath" />
  <IssueOverviewDrawer v-model="open.ISSUE" :issue-id="ids.ISSUE" :from="route.fullPath" />
  <PresalesOverviewDrawer v-model="open.PRESALES_SUPPORT" :support-id="ids.PRESALES_SUPPORT" :from="route.fullPath" />
  <RdProjectDrawer v-model="open.RD_PROJECT" :project-id="ids.RD_PROJECT" :from="route.fullPath" readonly />
  <ModalPanel v-if="deleting" v-model="deleteOpen" title="删除绩效调整" :dismissible="!deletingBusy">
    <p>确认删除 {{ deleting.userName }} 的 {{ deleting.assessmentMonth }} 绩效调整（{{ formatAdjustmentScore(deleting.adjustmentScore) }} 分）？</p>
    <p v-if="deleteFailure" class="inline-error" role="alert">{{ deleteFailure }}</p>
    <template #footer>
      <button class="button" type="button" :disabled="deletingBusy" @click="deleteOpen = false">取消</button>
      <button class="button primary" type="button" :disabled="deletingBusy" @click="confirmDelete">确认删除</button>
    </template>
  </ModalPanel>
</template>

<style scoped>
.adjustment-table { min-width: 980px; }
.adjustment-table .person-name { width: 128px; max-width: 150px; }
.adjustment-table .business-name { width: 240px; max-width: 280px; }
.score { text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }
.row-actions { flex-wrap: nowrap; white-space: nowrap; }
</style>
