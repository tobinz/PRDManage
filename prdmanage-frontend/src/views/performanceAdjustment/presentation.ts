import { reactive, ref } from 'vue'
import {
  performanceAdjustmentApi, type AdjustmentBusinessModule, type AdjustmentModuleType, type AdjustmentRow,
} from '../../api/performanceAdjustment'
import { useFormFeedback } from '../../composables/useFormFeedback'
import { useNotice } from '../../composables/useNotice'
import type { EntityId } from '../../utils/decimalString'

export const adjustmentModuleLabels: Record<AdjustmentModuleType, string> = {
  ISSUE: '需求与 Bug',
  PRESALES_SUPPORT: '售前技术支持',
  RD_PROJECT: '研发项目',
  OTHER: '其他',
}

export const adjustmentListPath = '/performance-adjustments'
export const adjustmentMonthPattern = /^[1-9]\d{3}-(?:0[1-9]|1[0-2])$/

export function adjustmentMonthInput(compact: string) {
  return compact.length === 6 ? compact.slice(0, 4) + '-' + compact.slice(4) : compact
}

export function compactAdjustmentMonth(month: string) {
  return month.replace('-', '')
}

export function formatAdjustmentScore(score: number) {
  return (score > 0 ? '+' : '') + score.toFixed(1)
}

export function adjustmentBusinessLabel(row: Pick<AdjustmentRow, 'moduleType' | 'businessReadable' | 'businessName' | 'businessNo'>) {
  if (row.moduleType === 'OTHER') return '—'
  return (row.businessReadable ? row.businessName : null) || row.businessNo || '关联业务不可查看'
}

export function useAdjustmentDrawers() {
  const open = reactive({ person: false, ISSUE: false, PRESALES_SUPPORT: false, RD_PROJECT: false })
  const ids = reactive<Record<keyof typeof open, EntityId | null>>({
    person: null, ISSUE: null, PRESALES_SUPPORT: null, RD_PROJECT: null,
  })

  function showPerson(id: EntityId) {
    ids.person = id
    open.person = true
  }

  function showTarget(module: AdjustmentBusinessModule, id: EntityId) {
    ids[module] = id
    open[module] = true
  }

  function showBusiness(row: AdjustmentRow) {
    if (row.businessReadable && row.moduleType !== 'OTHER' && row.businessId) showTarget(row.moduleType, row.businessId)
  }

  return { open, ids, showPerson, showBusiness, showTarget }
}

export function useAdjustmentRemoval(after: () => void | Promise<void>) {
  const row = ref<AdjustmentRow>()
  const open = ref(false)
  const { pending, failure, submit } = useFormFeedback()
  const { notify } = useNotice()

  function ask(target: AdjustmentRow) {
    row.value = target
    failure.value = ''
    open.value = true
  }

  function confirm() {
    const target = row.value
    if (!target) return
    return submit(async () => {
      await performanceAdjustmentApi.remove(target.id, target.version)
      open.value = false
      notify('绩效调整已删除')
      await after()
    })
  }

  return { row, open, pending, failure, ask, confirm }
}
