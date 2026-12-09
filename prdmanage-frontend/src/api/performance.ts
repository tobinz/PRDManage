import { request } from '../utils/http'
import type { EntityId } from '../utils/decimalString'
import type { IssueStatus } from './issue'
import type { AdjustmentModuleType } from './performanceAdjustment'
import type { PageQuery } from './rd'
import type { Page } from './system'

export const performanceMetrics = {
  APPLIED: { key: 'appliedCount', label: '当月申请数量' },
  CARRIED_OVER: { key: 'carriedOverCount', label: '延续数量' },
  TOTAL: { key: 'totalCount', label: '总任务数量' },
  COMPLETED: { key: 'completedCount', label: '当月完成数量' },
  OVERDUE_COMPLETED: { key: 'overdueCompletedCount', label: '逾期完成数量' },
  INCOMPLETE: { key: 'incompleteCount', label: '当月未完成数量' },
  OVERDUE_INCOMPLETE: { key: 'overdueIncompleteCount', label: '逾期未完成数量' },
} as const

export type PerformanceMetric = keyof typeof performanceMetrics
type CountField = typeof performanceMetrics[PerformanceMetric]['key']

export interface PerformancePerson {
  userId: EntityId
  userNo: string
  displayName: string
  departmentName: string
  status: 'ACTIVE' | 'DISABLED'
  employmentStatus: 'IN_SERVICE' | 'LEFT'
}

export interface PerformanceTaskRow extends PerformancePerson, Record<Exclude<CountField, 'appliedCount' | 'carriedOverCount'>, number> {
  score: number
  adjustmentScore: number
  finalScore: number
}

export interface PerformanceRow extends PerformanceTaskRow, Record<'appliedCount' | 'carriedOverCount', number> {}

export interface PerformancePeopleFilter {
  includeInactive?: boolean
  includeDeparted?: boolean
}

export type PerformanceDimension = 'ISSUE' | 'TASK' | 'TOTAL'

export interface PerformanceAnalysisQuery extends PerformancePeopleFilter {
  month: string
  dimension?: PerformanceDimension
  trendUserIds?: EntityId[]
  compareUserId?: EntityId
}

interface PerformancePoint { month: string; score: number }

export interface PerformanceAnalysis {
  dimension: PerformanceDimension
  statEndDate: string
  futureMonth: boolean
  trendMonths: string[]
  trends: { person: PerformancePerson; points: PerformancePoint[] }[]
  comparison: { person: PerformancePerson; current: PerformancePoint[]; previous: PerformancePoint[] } | null
}

export interface PerformanceIssue {
  id: EntityId
  issueNo: string
  title: string
  status: IssueStatus
  proposedOn: string
  expectedCompletionDate: string | null
  actualCompletionDate: string | null
  overdueDays: number
}

export interface PerformancePenalty extends PerformanceIssue {
  deduction: number
  deductionNote: string
  adjustmentScore: number | null
  adjustmentId: EntityId | null
}

export interface ScoreAdjustmentItem {
  id: EntityId
  assessmentMonth: string
  moduleType: AdjustmentModuleType
  businessId: EntityId | null
  businessNo: string | null
  businessName: string | null
  businessReadable: boolean
  adjustmentScore: number
  description: string
  adjustedBy: EntityId
  adjustedByName: string
  adjustedOn: string
}

export interface ScoreDetail {
  month: string
  statEndDate: string
  userId: EntityId
  displayName: string
  baseScore: number
  overdueDeduction: number
  noOverdueBonus: number
  applicationBonus: number
  score: number
  adjustmentScore: number
  finalScore: number
  maxFinalScore: number
  adjustmentCount: number
  adjustmentsVisible: boolean
  adjustmentScopeAllowed: boolean
  adjustments: ScoreAdjustmentItem[]
  penalties: PerformancePenalty[]
}

interface PerformanceQuery extends PageQuery, PerformancePeopleFilter {
  month: string
  q?: string
}

export const performanceApi = {
  list: (params: PerformanceQuery) => request<Page<PerformanceRow> & { month: string }>({
    url: '/performance', params,
  }),
  tasks: (params: PerformanceQuery) => request<Page<PerformanceTaskRow> & { month: string }>({
    url: '/performance/tasks', params,
  }),
  people: (params: PageQuery & PerformancePeopleFilter & { q?: string }) => request<Page<PerformancePerson>>({
    url: '/performance/people', params,
  }),
  analysis: (params: PerformanceAnalysisQuery) => request<PerformanceAnalysis>({
    url: '/performance/analysis', params, paramsSerializer: { indexes: null },
  }),
  scoreDetail: (userId: EntityId, month: string) => request<ScoreDetail>({
    url: `/performance/users/${userId}/score-detail`, params: { month },
  }),
  issues: (userId: EntityId, params: PageQuery & { month: string; metric: PerformanceMetric }) =>
    request<Page<PerformanceIssue>>({ url: `/performance/users/${userId}/issues`, params }),
}
