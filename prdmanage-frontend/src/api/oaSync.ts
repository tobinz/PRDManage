import { operationsBase } from './issue'
import type { SupportTab, SupportWorkflow } from './supportTypes'
import type { Page } from './system'
import { http, request } from '../utils/http'
import type { EntityId, EntityVersion } from '../utils/decimalString'

export const reasonLabels = {
  CUSTOMER: '客户待维护', PRODUCT: '产品待关联', TYPE: '类型待确认', CONFLICT: '来源差异待核实',
} as const
export type OaReason = keyof typeof reasonLabels
export const presalesReasonLabels = { CUSTOMER: '客户待关联', CONFLICT: reasonLabels.CONFLICT } as const
export type PresalesOaReason = keyof typeof presalesReasonLabels
export interface OaSettings {
  enabled: boolean
  workflowType: string
  endpointUrl: string
  startDate: string
  timeoutSeconds: number
  priorityItemId: EntityId | null
  version: EntityVersion
}
export type PresalesOaSettings = Omit<OaSettings, 'priorityItemId'>
export interface OaRun {
  runId: EntityId
  trigger?: 'MANUAL' | 'SCHEDULED'
  roundId?: EntityId | null
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'PARTIAL_FAILED' | 'FAILED'
  stage: 'QUEUED' | 'FETCHING' | 'APPLYING' | 'REPLAYING' | 'DONE'
  startDate: string | null
  workflowType?: string
  mode?: SyncMode
  rawRowCount: number | null
  totalCount: number | null
  processedCount: number
  createdCount: number
  updatedCount: number
  unchangedCount: number
  failedCount: number
  pendingCount: number
  batchError: string | null
  failureExportable: boolean
  stopping: boolean
  startedAt: string
  finishedAt: string | null
}
export interface OaSource {
  danh: string
  rawRows: Record<string, unknown>[]
  contentHash: string
  syncedAt: string
  pendingReasons: OaReason[]
  customerId: EntityId | null
  customerName: string | null
  version: EntityVersion
}
export interface PresalesOaSource extends Omit<OaSource, 'pendingReasons'> {
  expectedState?: 'UNVERIFIED' | 'VALUE' | 'CARRIED' | 'MISSING' | 'CLEARED' | 'INVALID' | null
  expectedDate?: string | null
  pendingReasons: PresalesOaReason[]
}

export interface OaFieldBatch {
  workflowType: SupportTab
  runId: EntityId
  origin: 'INITIAL' | 'MANUAL' | 'SCHEDULED'
  requestDate: string | null
  dateProvided: boolean
  status: 'SUCCEEDED' | 'PARTIAL_FAILED' | 'FAILED'
  finishedAt: string
  rowCount: number
}
export interface OaFieldValue {
  kind: 'MISSING' | 'NULL' | 'STRING' | 'NUMBER' | 'BOOLEAN' | 'OBJECT' | 'ARRAY' | 'CONFLICT'
  value: string | null
}
export interface OaFieldVariant extends OaFieldValue {
  originalKey: string
  occurrenceNo: number
}
export interface OaField extends OaFieldValue {
  key: string
  label: string
  variants: OaFieldVariant[]
}
export interface OaFieldRow {
  sourceLine: number
  detailNo: number
  fields: OaField[]
}
export interface OaNodeCheck {
  cutoff: string
  selectedRunId: EntityId | null
  decision: 'NOT_SELECTED' | 'EXCLUDED' | 'PENDING' | 'CANDIDATE'
  reasonCode: 'NO_SUCCESS' | 'OTHER_BATCH' | 'NODE_EXCLUDED' | 'NODE_MISSING' | 'NODE_CONFLICT' | 'NODE_ELIGIBLE'
}
export interface OaFieldBatches extends Page<OaFieldBatch> {
  notice: string | null
}
export interface OaFieldRows extends Page<OaFieldRow> {
  nodeCheck: OaNodeCheck | null
}

function sourceApi<T extends OaSource | PresalesOaSource>(base: string, workflowType?: SupportWorkflow) {
  const path = (id: EntityId) => base + '/' + id + '/oa-source'
  const params = workflowType ? { workflowType } : undefined
  return {
    source: (id: EntityId, signal?: AbortSignal) => request<T | null>({ url: path(id), params, signal }),
    batches: (id: EntityId, pageNum: number, pageSize: number, signal?: AbortSignal) =>
      request<OaFieldBatches>({ url: path(id) + '/batches', params: { ...params, pageNum, pageSize }, signal }),
    rows: (id: EntityId, runId: EntityId, pageNum: number, pageSize: number, signal?: AbortSignal) =>
      request<OaFieldRows>({ url: path(id) + '/batches/' + runId + '/rows', params: { ...params, pageNum, pageSize }, signal }),
  }
}
export type OaSourceApi<T extends OaSource | PresalesOaSource> = ReturnType<typeof sourceApi<T>>

export type SyncMode = 'DEFAULT' | 'INCREMENTAL' | 'FULL'

export interface OaInitializationItem {
  workflowType: SupportTab
  version: EntityVersion
  state: 'NEW' | 'RUNNING' | 'SUCCEEDED' | 'RETRYABLE'
  runId: EntityId | null
  runStatus: OaRun['status'] | null
  reasonCode: 'BUSY' | 'CONFIG_INVALID' | 'PARTIAL_FAILED' | 'STOPPED' | 'INTERRUPTED' | 'FAILED' | null
  requestDate: string | null
  rawRowCount: number | null
  capturedRowCount: number | null
  totalCount: number | null
  processedCount: number | null
  failedCount: number | null
}
export interface OaInitializationProgress {
  complete: boolean
  items: OaInitializationItem[]
}

const initializationPath = '/oa-sync/field-initialization'
export const oaInitializationApi = {
  progress: (signal?: AbortSignal) => request<OaInitializationProgress>({ url: initializationPath, signal }),
  start: (versions: Record<SupportTab, EntityVersion>, signal?: AbortSignal) =>
    request<OaInitializationProgress>({ url: initializationPath, method: 'post', data: { versions }, signal }),
}

function syncApi<T extends PresalesOaSettings>(base: string, workflowType?: SupportWorkflow) {
  const params = workflowType ? { workflowType } : undefined
  const runs = base + '/runs'
  const settings = base + '/settings'
  return {
    settings: (signal?: AbortSignal) => request<T>({ url: settings, params, signal }),
    save: (data: Omit<T, 'workflowType'>) => request<T>({ method: 'post', url: settings, params, data }),
    start: (data?: { startDate?: string; mode?: SyncMode }, signal?: AbortSignal) =>
      request<{ runId: EntityId; reused: boolean }>({ method: 'post', url: runs, data, params, signal }),
    latest: (signal?: AbortSignal) => request<OaRun | null>({ url: runs + '/latest', params, signal }),
    run: (id: EntityId, signal?: AbortSignal) => request<OaRun>({ url: runs + '/' + id, params, signal }),
    stop: (id: EntityId, signal?: AbortSignal) =>
      request<OaRun>({ method: 'post', url: runs + '/' + id + '/cancel', params, signal }),
    failures: async (id: EntityId, signal?: AbortSignal) =>
      (await http.get<Blob>(runs + '/' + id + '/failures.xlsx', { responseType: 'blob', params, signal })).data,
  }
}

export function issueSyncFor(operations: boolean) {
  const base = operations ? operationsBase : '/issues'
  return {
    ...syncApi<OaSettings>('/oa-sync'),
    ...sourceApi<OaSource>(base),
    acknowledge: (id: EntityId, contentHash: string) => request<OaSource>({
      url: base + '/' + id + '/oa-source/acknowledge', method: 'post', data: { contentHash },
    }),
    customer: (id: EntityId, version: EntityVersion, customerName: string) => request<OaSource>({
      url: '/oa-sync/issues/' + id + '/customer', method: 'post', data: { version, customerName },
    }),
  }
}

export const oaSyncApi = issueSyncFor(false)

export function supportSyncFor(workflowType: SupportWorkflow) {
  const params = { workflowType }
  return {
    ...syncApi<PresalesOaSettings>('/oa-sync/presales', workflowType),
    ...sourceApi<PresalesOaSource>('/presales-supports', workflowType),
    acknowledge: (id: EntityId, contentHash: string) => request<PresalesOaSource>({
      params, url: '/presales-supports/' + id + '/oa-source/acknowledge', method: 'post', data: { contentHash },
    }),
    customer: (id: EntityId, version: EntityVersion, customerName: string) => request<PresalesOaSource>({
      params, url: '/oa-sync/presales/' + id + '/customer', method: 'post', data: { version, customerName },
    }),
  }
}
