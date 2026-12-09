import type { EntityId, EntityVersion } from '../utils/decimalString'
import { request } from '../utils/http'
import type { PrivateFile } from './file'
import type { Page } from './system'

export type AdjustmentModuleType = 'ISSUE' | 'PRESALES_SUPPORT' | 'RD_PROJECT' | 'OTHER'
export type AdjustmentBusinessModule = Exclude<AdjustmentModuleType, 'OTHER'>
export type CandidateCategory = 'OVERDUE' | 'COMPLETED' | 'ALL'
export type BusinessHistoryMode = 'HISTORICAL' | 'CURRENT_MONTH'

interface PageQuery {
  pageNum?: number
  pageSize?: number
}

export interface AdjustmentQuery extends PageQuery {
  assessmentMonth?: string
  moduleType?: AdjustmentModuleType
  userId?: EntityId
  q?: string
}

export interface BusinessOptionsQuery extends PageQuery {
  moduleType: AdjustmentBusinessModule
  q?: string
  businessId?: EntityId
}

export interface AdjustmentWrite {
  assessmentMonth: string
  moduleType: AdjustmentModuleType
  businessId: EntityId | null
  userId: EntityId
  adjustmentScore: number
  description: string
  attachmentFileIds?: EntityId[]
}

export interface BusinessOwner {
  userId: EntityId
  displayName: string
  userNo: string
  departmentName: string | null
}

export interface AdjustmentBusinessOption {
  businessId: EntityId
  businessNo: string
  businessName: string
  owners: BusinessOwner[]
  managerId?: EntityId | null
}

export interface AdjustmentRow extends AdjustmentWrite {
  id: EntityId
  userName: string
  userNo: string
  businessNo: string | null
  businessName: string | null
  businessReadable: boolean
  performanceDeduction: number
  scoreAfterAdjustment: number
  adjustedBy: EntityId
  adjustedByName: string
  adjustedOn: string
  createTime: string
  updateTime: string
  version: EntityVersion
}

export interface AdjustmentDetail extends AdjustmentRow {
  attachments: PrivateFile[]
}

export interface UserMonthQuery {
  assessmentMonth: string
  userId: EntityId
}

export interface UserMonthAdjustments extends UserMonthQuery {
  totalAdjustmentScore: number
  totalCount: number
  page: Page<AdjustmentRow>
}

export interface WizardCandidateQuery extends UserMonthQuery, PageQuery {
  moduleType: AdjustmentBusinessModule
  category: CandidateCategory
  q?: string
}

export interface WizardCandidate {
  businessId: EntityId
  businessNo: string
  businessName: string
  ownerNames: string[]
  proposedOn: string | null
  status: string
  requiredCompletionDate: string | null
  expectedCompletionDate: string | null
  actualCompletionDate: string | null
  performanceDeduction: number
  historicalAdjustmentScore: number
  historicalAdjustmentCount: number
  currentMonthAdjustmentScore: number
  currentMonthAdjustmentId: EntityId | null
}

export type BusinessHistoryQuery = { moduleType: AdjustmentBusinessModule; businessId: EntityId } & (
  { mode: 'HISTORICAL'; assessmentMonth?: never; userId?: never } | ({ mode: 'CURRENT_MONTH' } & UserMonthQuery)
)

export interface BusinessAdjustmentHistory {
  mode: BusinessHistoryMode
  moduleType: AdjustmentBusinessModule
  businessId: EntityId
  businessNo: string
  businessName: string
  totalScore: number
  totalCount: number
  hiddenCount: number
  items: AdjustmentRow[]
}

export interface AdjustmentKey extends UserMonthQuery {
  moduleType: AdjustmentModuleType
  businessId: EntityId | null
}

export interface AdjustmentLookup extends AdjustmentKey {
  userName: string
  userNo: string
  businessNo: string | null
  businessName: string | null
  performanceDeduction: number
  existing: AdjustmentDetail | null
}

const base = '/performance-adjustments'
export const performanceAdjustmentApi = {
  list: (params: AdjustmentQuery) => request<Page<AdjustmentRow>>({ url: base, params }),
  get: (id: EntityId) => request<AdjustmentDetail>({ url: `${base}/${id}` }),
  businessOptions: (params: BusinessOptionsQuery) =>
    request<Page<AdjustmentBusinessOption>>({ url: `${base}/business-options`, params }),
  userMonth: (params: UserMonthQuery & PageQuery) =>
    request<UserMonthAdjustments>({ url: `${base}/user-month`, params }),
  wizardCandidates: (params: WizardCandidateQuery) =>
    request<Page<WizardCandidate>>({ url: `${base}/wizard-candidates`, params }),
  businessHistory: (params: BusinessHistoryQuery) =>
    request<BusinessAdjustmentHistory>({ url: `${base}/business-history`, params }),
  lookup: (params: AdjustmentKey) => request<AdjustmentLookup>({ url: `${base}/lookup`, params }),
  create: (data: AdjustmentWrite) => request<AdjustmentDetail>({ method: 'post', url: base, data }),
  update: (id: EntityId, data: AdjustmentWrite & { version: EntityVersion }) =>
    request<AdjustmentDetail>({ method: 'put', url: `${base}/${id}`, data }),
  remove: (id: EntityId, version: EntityVersion) =>
    request<null>({ method: 'delete', url: `${base}/${id}`, params: { version } }),
}
