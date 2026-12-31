<script setup lang="ts" generic="T extends OaSource | PresalesOaSource">
import { nextTick, onBeforeUnmount, ref, shallowRef, useTemplateRef, watch } from 'vue'
import type {
  OaFieldBatches, OaFieldRows, OaFieldValue, OaSource, OaSourceApi, PresalesOaSource,
} from '../../api/oaSync'
import { describeError } from '../../composables/useFormFeedback'
import { useSessionStore } from '../../stores/session'
import type { EntityId } from '../../utils/decimalString'
import { formatTime } from '../../utils/format'
import { ApiError } from '../../utils/http'
import ListPager from './ListPager.vue'
import LoadFeedback from './LoadFeedback.vue'

const props = defineProps<{ api: OaSourceApi<T>; objectId: EntityId }>()
const session = useSessionStore()
const source = shallowRef<T | null>()
const expanded = ref(false)
const batches = shallowRef<OaFieldBatches>()
const selected = ref<EntityId>()
const rows = shallowRef<OaFieldRows>()
const loading = ref<'source' | 'batches' | 'rows'>()
const sourceError = ref('')
const historyError = ref('')
const batchList = useTemplateRef('batchList')
const rowTitle = useTemplateRef('rowTitle')
let controller: AbortController | undefined

const origins = { INITIAL: '首次全量', SCHEDULED: '定时同步', MANUAL: '手动同步' }
const statuses = { SUCCEEDED: '成功', PARTIAL_FAILED: '部分失败', FAILED: '失败' }
const reasons = {
  NO_SUCCESS: '截至统计日没有成功同步记录，本批未采信。',
  OTHER_BATCH: '本批未采信，节点判断以采信批次为准。',
  NODE_EXCLUDED: '当前处理节点不在考核范围，不计分。',
  NODE_MISSING: '节点待核，缺少当前处理节点。',
  NODE_CONFLICT: '节点待核，多行的当前处理节点存在冲突。',
  NODE_ELIGIBLE: '节点符合候选条件，还需核对月份、责任人和日期。',
}

function valueType(field: OaFieldValue) {
  switch (field.kind) {
    case 'MISSING': return '未提供'
    case 'NULL': return '空值（null）'
    case 'STRING': return field.value === '' ? '空字符串' : /^\p{White_Space}+$/u.test(field.value ?? '') ? '纯空白' : ''
    case 'NUMBER': return '数字'
    case 'BOOLEAN': return '布尔值'
    case 'OBJECT': return '异常类型（对象）'
    case 'ARRAY': return '异常类型（数组）'
    case 'CONFLICT': return '同名字段冲突'
  }
}

function reset() {
  controller?.abort()
  loading.value = undefined
  expanded.value = false
  batches.value = undefined
  selected.value = undefined
  rows.value = undefined
  historyError.value = ''
}

async function read(target: 'source' | 'batches' | 'rows', pageNum = 1, pageSize = 10, runId?: EntityId) {
  controller?.abort()
  controller = new AbortController()
  const { signal } = controller
  const { api, objectId } = props
  loading.value = target
  historyError.value = ''
  selected.value = runId
  rows.value = undefined
  if (target !== 'rows') batches.value = undefined
  if (target === 'source') {
    source.value = undefined
    sourceError.value = ''
    expanded.value = false
  }
  try {
    if (target === 'source') {
      const data = await api.source(objectId, signal)
      if (!signal.aborted) source.value = data
    } else if (target === 'batches') {
      const data = await api.batches(objectId, pageNum, pageSize, signal)
      if (!signal.aborted) batches.value = data
    } else if (runId) {
      const data = await api.rows(objectId, runId, pageNum, pageSize, signal)
      if (!signal.aborted) rows.value = data
    }
  } catch (error) {
    if (signal.aborted) return
    if (target === 'source' || (error instanceof ApiError && [401, 403, 404].includes(error.status))) {
      reset()
      source.value = undefined
      sourceError.value = describeError(error)
    } else historyError.value = describeError(error)
  } finally {
    if (!signal.aborted) loading.value = undefined
  }
}

function toggle() {
  if (expanded.value) return reset()
  expanded.value = true
  void read('batches')
}

async function showRows(runId: EntityId | undefined, page = 1, size = 10) {
  if (!runId) return
  await read('rows', page, size, runId)
  await nextTick()
  if (selected.value === runId) {
    rowTitle.value?.focus({ preventScroll: true })
    rowTitle.value?.scrollIntoView({ block: 'start' })
  }
}

function returnToBatch() {
  batchList.value?.querySelector<HTMLButtonElement>('[aria-pressed="true"]')?.focus()
}

watch([() => props.api, () => props.objectId], () => read('source'), { immediate: true })
watch(() => session.user, (user, previous) => {
  if (!user || user.id !== previous?.id) {
    reset()
    source.value = undefined
    sourceError.value = '登录信息已变更，请重新打开来源。'
    return
  }
  // The shell refreshes the account on visibility changes. Scope can change without a role change.
  if (selected.value) void read('rows', rows.value?.pageNum, rows.value?.pageSize, selected.value)
  else if (expanded.value) void read('batches', batches.value?.pageNum, batches.value?.pageSize)
  else void read('source')
})
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <LoadFeedback :loading="loading === 'source'" :failure="sourceError" :empty="source === null"
    empty-text="暂无 OA 来源记录" @retry="read('source')">
    <template v-if="source">
      <slot name="summary" :source="source" />
      <section class="oa-history">
        <button type="button" class="button" :aria-expanded="expanded" @click="toggle">
          <span aria-hidden="true">{{ expanded ? '▾' : '▸' }}</span>同步批次
        </button>
        <template v-if="expanded">
          <p v-if="loading === 'batches'" role="status">正在获取同步批次…</p>
          <p v-if="historyError" role="alert" class="inline-error">{{ historyError }}
            <button class="text-button" type="button" @click="read('batches')">重新加载批次</button>
          </p>
          <p v-if="batches && !batches.items.length" class="muted">{{ batches.notice || '该单据暂无同步批次' }}</p>
          <section v-else-if="batches" ref="batchList" aria-label="同步批次列表" class="oa-list">
            <button v-for="batch in batches.items" :key="batch.runId" class="oa-batch" type="button"
              :aria-pressed="batch.runId === selected" @click="showRows(batch.runId)">
              <span>批次 <strong class="mono">{{ batch.runId }}</strong> · {{ origins[batch.origin] }}</span>
              <span :class="{ 'field-error':batch.status !== 'SUCCEEDED' }">{{ statuses[batch.status] }} · {{ batch.rowCount }} 行</span>
              <span class="muted">{{ formatTime(batch.finishedAt) }} · {{ batch.dateProvided ? '起始日期 ' + batch.requestDate : '未传日期' }}</span>
            </button>
            <ListPager v-bind="{ total:batches.total, pageNum:batches.pageNum, pageSize:batches.pageSize }"
              @page="read('batches', $event, batches.pageSize)" @size="read('batches', 1, $event)" />
          </section>
          <p v-if="loading === 'rows'" role="status">正在获取来源明细…</p>
          <section v-if="rows" aria-label="来源明细" class="oa-list">
            <div class="oa-row-heading">
              <h3 ref="rowTitle" tabindex="-1">批次 <span class="mono">{{ selected }}</span></h3>
              <button type="button" class="text-button" @click="returnToBatch">返回批次</button>
            </div>
            <div v-if="rows.nodeCheck" class="oa-node-check">
              <strong>截至统计日的节点判断</strong>
              <p>统计日 {{ rows.nodeCheck.cutoff }} · 采信批次 {{ rows.nodeCheck.selectedRunId ?? '无' }}</p>
              <p>{{ reasons[rows.nodeCheck.reasonCode] }}</p>
              <p class="muted">历史成绩及签批依据请查看原月表版本。</p>
            </div>
            <p v-if="!rows.items.length" class="muted">该批次暂无本单明细</p>
            <details v-for="(row, index) in rows.items" :key="row.detailNo" :open="index === 0">
              <summary>明细 {{ row.detailNo }} · 来源行 {{ row.sourceLine }}</summary>
              <dl class="oa-fields">
                <template v-for="field in row.fields" :key="field.key">
                  <dt>{{ field.label }}<small class="mono">{{ field.key }}</small></dt>
                  <dd>
                    <small v-if="valueType(field)">{{ valueType(field) }}</small>
                    <span v-if="field.value !== null" class="oa-field-value">{{ field.value }}</span>
                    <div v-for="variant in field.variants" :key="variant.occurrenceNo" class="oa-variant">
                      <strong>{{ variant.occurrenceNo }} · {{ variant.originalKey }}</strong>
                      <small v-if="valueType(variant)">{{ valueType(variant) }}</small>
                      <span v-if="variant.value !== null" class="oa-field-value">{{ variant.value }}</span>
                    </div>
                  </dd>
                </template>
              </dl>
            </details>
            <ListPager v-bind="{ total:rows.total, pageNum:rows.pageNum, pageSize:rows.pageSize }"
              @page="showRows(selected, $event, rows.pageSize)" @size="showRows(selected, 1, $event)" />
          </section>
        </template>
      </section>
      <slot name="records" :source="source" />
    </template>
  </LoadFeedback>
</template>

<style scoped>
.oa-history { margin-top: 14px; font-size: 13px; overflow-wrap: anywhere; }
.oa-history > p, .oa-list { margin-top: 10px; }
.oa-list { min-width: 0; border: 1px solid var(--border); border-radius: 6px; }
.oa-batch {
  display: flex;
  flex-wrap: wrap;
  gap: 3px 8px;
  justify-content: space-between;
  width: 100%;
  padding: 10px;
  border: none;
  color: inherit;
  background: transparent;
  text-align: left;
  line-height: 1.5;
}
.oa-batch span { max-width: 100%; white-space: normal; overflow-wrap: anywhere; }
.oa-batch .muted { flex-basis: 100%; font-size: 12px; }
.oa-batch + .oa-batch, details { border-top: 1px solid var(--border); }
.oa-batch:hover, .oa-batch[aria-pressed="true"] { background: var(--hover); }
.oa-batch[aria-pressed="true"] { box-shadow: inset 3px 0 var(--accent); }
.oa-node-check { padding: 12px; background: var(--subtle); line-height: 1.6; }
.oa-row-heading { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; padding-right: 10px; }
.oa-list h3, summary { margin: 0; padding: 10px; font-size: 13px; font-weight: 600; }
summary { cursor: pointer; }
.oa-fields { display: grid; grid-template-columns: minmax(0, 36%) minmax(0, 1fr); margin: 0; padding: 0 10px 10px; gap: 10px; }
.oa-fields dd { margin: 0; }
.oa-fields dt, .oa-fields small { color: var(--muted); display: block; }
.oa-fields small { font-size: 12px; }
.oa-field-value { display: block; white-space: break-spaces; overflow-wrap: anywhere; }
.oa-variant { margin-top: 6px; }
</style>
