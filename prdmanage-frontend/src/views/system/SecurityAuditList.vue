<script setup lang="ts">
import { computed, useId } from 'vue'
import { securityAuditApi, type AuditRow } from '../../api/securityAudit'
import BusinessResults from '../../components/common/BusinessResults.vue'
import ListFilters from '../../components/common/ListFilters.vue'
import PersonSelect from '../../components/common/PersonSelect.vue'
import { useBusinessList } from '../../composables/useBusinessList'
import { useListState } from '../../composables/useListState'
import { formatTime } from '../../utils/format'

const targets: Record<string, string> = {
  USER: '人员', ROLE: '角色', DEPARTMENT: '部门', DICTIONARY: '字典', DICTIONARY_ITEM: '字典项',
  RD_PROJECT: '研发项目', RD_TASK: '研发任务', RD_TASK_PACKAGE: '研发任务包', RD_PROJECT_MEMBER: '研发项目成员',
  ISSUE: '需求与 Bug', PRESALES_SUPPORT: '售前技术支持', INTEGRATION_PROJECT: '集成项目',
  PERFORMANCE_ADJUSTMENT: '绩效调整',
  INTEGRATION_TASK: '交付任务', INTEGRATION_CONTACT: '项目联系人', INSTALLED_DEVICE: '安装设备',
  HARDWARE_PRODUCT: '硬件产品', SOFTWARE_PRODUCT: '软件产品', DEVICE_MODEL: '设备型号',
  DOCUMENT: '文档', COMMENT: '评论', EXPORT: '表格导出', FILE: '文件',
  OA_SYNC_RUN: '工单同步批次', PRESALES_OA_SYNC_RUN: '售前同步批次', RD_PROJECT_IMPORT_RUN: '研发导入批次',
}
const actions: Record<string, string> = {
  CREATE: '新建', UPDATE: '修改', DELETE: '删除', LOGIN: '登录', LOGOUT: '退出',
  'USER/UPDATE': '修改人员', 'COMMENT/CREATE': '发布评论', 'COMMENT/UPDATE': '编辑评论', 'COMMENT/DELETE': '移除评论',
  OA_UPDATE: '同步变更', EXPORT_REQUESTED: '表格导出已受理', DOWNLOAD_REQUESTED: '文件下载已受理',
  FAILURE_EXPORT_REQUESTED: '失败明细导出已受理', GANTT_EXPORT_REQUESTED: '甘特图导出已受理',
  GANTT_PRINT_REQUESTED: '甘特图打印已发起', CLEANUP_REQUESTED: '手动文件清理已受理',
  START: '启动', 'RD_PROJECT_IMPORT_RUN/START': '启动研发导入',
  IMPORT_RECALCULATE: '导入后重算项目日期', COMPLETE: '完成', CANCEL: '取消',
  HISTORICAL_STATUS: '历史状态更新', HISTORICAL_DATE: '历史日期更新',
}
const metadataKeys: Record<string, string> = {
  changedFields: '变更字段', statusBefore: '变更前状态', statusAfter: '变更后状态', objectType: '关联对象',
  objectId: '关联对象编号', runId: '批次编号', changeKinds: '变更类型', resource: '资源', format: '格式',
  scope: '导出范围', rowCount: '行数', packageId: '任务包编号',
  cutoffDate: '更新截止日期',
  actualCompletionDateBefore: '更新前实际完成日期', actualCompletionDateAfter: '更新后实际完成日期',
  actualDateSource: '实际完成日期取值来源',
  expectedCompletionDateBefore: '更新前预计完成日期', expectedCompletionDateAfter: '更新后预计完成日期',
  expectedDateSource: '预计完成日期取值来源',
}
const values: Record<string, string> = {
  employmentStatus: '在职状态', hireDate: '入职日期', departureDate: '离职日期', IN_SERVICE: '在职', LEFT: '离职',
  OWNERS: '参与人', SOURCE: '来源', REVIEW_FLAGS: '待维护标志', CURRENT_PAGE: '当前页', FILTERED_ALL: '筛选结果',
  PRINT: '打印', 'rd-projects': '研发项目', tasks: '研发任务', issues: '需求与 Bug', 'presales-supports': '售前技术支持',
  'integration-projects': '集成项目', products: '产品', 'device-models': '设备型号', roles: '角色',
  'role-permissions': '角色权限', performance: '绩效考核',
}
function label(labels: Record<string, string>, key: string) {
  return Object.hasOwn(labels, key) ? labels[key] : key
}
function actionLabel(row: AuditRow) {
  const key = `${row.targetType}/${row.action}`
  return Object.hasOwn(actions, key) ? actions[key] : label(actions, row.action)
}
function metadataText(key: string, data: AuditRow['metadata'][string] | null) {
  if (data == null || data === '') return '—'
  const names = key === 'objectType' ? targets : values
  return Array.isArray(data) ? data.map(value => label(names, value)).join('、') : label(names, String(data))
}

const { state, query, reset, changeSize } = useListState('/system/security-audit', {
  actorId: '', targetType: '', action: '', fromDate: '', toDate: '',
})
const actorId = computed({
  get: () => state.draft.actorId || null,
  set: value => { state.draft.actorId = value ?? '' },
})
const actorInput = useId()
const targetOptions = useId()
const actionOptions = useId()
const filters = computed(() => ({
  actorId: state.filters.actorId || undefined,
  targetType: state.filters.targetType.trim() || undefined,
  action: state.filters.action.trim() || undefined,
  fromDate: state.filters.fromDate || undefined,
  toDate: state.filters.toDate || undefined,
}))
const { rows, total, loading, failure, load } = useBusinessList(state, filters, securityAuditApi.list)
</script>

<template>
  <ListFilters @query="query" @reset="reset">
    <div class="filter-field">
      <label :for="actorInput">经办人</label>
      <PersonSelect :id="actorInput" v-model="actorId" include-inactive />
    </div>
    <label class="filter-field">对象类型
      <input v-model="state.draft.targetType" :list="targetOptions" maxlength="32" />
      <datalist :id="targetOptions">
        <option v-for="(text, code) in targets" :key="code" :value="code">{{ text }}</option>
      </datalist>
    </label>
    <label class="filter-field">动作
      <input v-model="state.draft.action" :list="actionOptions" maxlength="40" />
      <datalist :id="actionOptions">
        <template v-for="(text, code) in actions" :key="code">
          <option v-if="!code.includes('/')" :value="code">{{ text }}</option>
        </template>
      </datalist>
    </label>
    <label class="filter-field">起始日期<input v-model="state.draft.fromDate" type="date" /></label>
    <label class="filter-field">截止日期<input v-model="state.draft.toDate" type="date" /></label>
  </ListFilters>
  <BusinessResults title="安全审核日志" :total="total" :loading="loading" :failure="failure"
    :page-num="state.pageNum" :page-size="state.pageSize"
    @retry="load" @size="changeSize" @page="state.pageNum = $event">
    <template #actions><button type="button" class="button" @click="load">刷新</button></template>
    <table class="business-table">
      <thead>
        <tr>
          <th scope="col">时间</th><th scope="col" class="table-name">经办人</th>
          <th scope="col" class="table-name">对象类型</th><th scope="col">对象编号</th>
          <th scope="col" class="table-name">动作</th><th scope="col">摘要</th><th scope="col">请求编号</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.id">
          <td class="table-date" :title="row.createTime">{{ formatTime(row.createTime) }}</td>
          <td class="table-name">{{ row.actorName || row.actorId || '—' }}</td>
          <td class="table-name">{{ label(targets, row.targetType) }}</td>
          <td class="mono">{{ row.targetId === '0' ? '—' : row.targetId }}</td>
          <td class="table-name">{{ actionLabel(row) }}</td>
          <td class="audit-summary">
            <dl v-if="Object.keys(row.metadata).length">
              <div v-for="(data, key) in row.metadata" :key="key">
                <dt>{{ label(metadataKeys, key) }}</dt><dd>{{ metadataText(key, data) }}</dd>
              </div>
            </dl>
            <span v-else>—</span>
          </td>
          <td class="mono audit-request">{{ row.requestId || '—' }}</td>
        </tr>
      </tbody>
    </table>
  </BusinessResults>
</template>

<style scoped>
.audit-summary { min-width: 126px; max-width: 255px; overflow-wrap: anywhere; }
.audit-summary dl { margin: 0; }
.audit-summary dl div { display: flex; flex-wrap: wrap; gap: 0 8px; }
.audit-summary dt { color: var(--muted); }
.audit-summary dd { margin: 0; }
.audit-request { max-width: 180px; overflow-wrap: anywhere; }
</style>
