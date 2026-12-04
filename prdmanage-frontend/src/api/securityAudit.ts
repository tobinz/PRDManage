import { request } from '../utils/http'
import type { Page } from './system'
import type { EntityId } from '../utils/decimalString'

export interface SecurityAuditQuery {
  actorId?: EntityId
  targetType?: string
  action?: string
  fromDate?: string
  toDate?: string
  pageNum?: number
  pageSize?: number
}

export interface AuditRow {
  id: EntityId
  actorId: EntityId | null
  actorName: string | null
  targetType: string
  targetId: EntityId
  action: string
  createTime: string
  requestId: string | null
  metadata: Record<string, string | number | string[]>
}

export const securityAuditApi = {
  list: (params: SecurityAuditQuery) =>
    request<Page<AuditRow>>({ url: '/system/security-audit', params }),
}
