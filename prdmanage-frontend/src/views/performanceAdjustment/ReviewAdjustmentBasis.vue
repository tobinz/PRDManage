<script setup lang="ts">
import { onScopeDispose, ref, shallowRef, watch } from 'vue'
import { monthlyReview, isReviewConflict, type AdjustmentBasis, type AdjustmentTarget } from '../../api/monthlyReview'
import { describeError } from '../../composables/useFormFeedback'
import { ApiError } from '../../utils/http'
import { checkReviewDenial } from '../performance/review/reviewRefresh'
import { deduction } from './adjustments'

const props = defineProps<{ month: string; target: AdjustmentTarget; changeId: string; initial: string }>()
const emit = defineEmits<{ refresh: [] }>()
const revision = ref(props.initial)
const basis = shallowRef<AdjustmentBasis>()
const error = ref('')
const stale = ref(false)
const loading = ref(false)
let pending: AbortController | undefined
function clear() {
  pending?.abort()
  loading.value = stale.value = false
  basis.value = undefined
  error.value = ''
}
watch([revision, () => props.month, () => props.target, () => props.changeId], clear, { flush: 'sync' })
onScopeDispose(clear)
async function lookup() {
  clear()
  if (!/^[1-9]\d{0,18}$/.test(revision.value)) {
    error.value = '请输入有效的月表版号。'
    return
  }
  const { signal } = pending = new AbortController()
  loading.value = true
  try {
    const result = await monthlyReview.adjustmentBasis(props.month, {
      userId: props.target.userId, indicator: props.target.indicator, revision: props.target.revision,
      changeId: props.changeId, evidenceRevision: revision.value,
    }, signal)
    if (!signal.aborted) basis.value = result
  } catch (e) {
    if (signal.aborted) return
    checkReviewDenial(e)
    stale.value = isReviewConflict(e)
    error.value = e instanceof ApiError && e.status === 404 ? '此版无可查看的同单依据。' : describeError(e)
  } finally { if (!signal.aborted) loading.value = false }
}
</script>

<template>
  <details @toggle="!($event.target as HTMLDetailsElement).open && clear()">
    <summary>按月表版号查看本单依据</summary>
    <form @submit.prevent="lookup">
      <label>月表版号 <input v-model.trim="revision" maxlength="19" inputmode="numeric" /></label>
      <button class="button" :disabled="loading">{{ loading ? '查询中' : '查询依据' }}</button>
      <button v-if="stale" class="button" type="button" @click="emit('refresh')">刷新月表</button>
    </form>
    <p v-if="error" role="alert">{{ error }}</p>
    <div v-if="basis" aria-live="polite">
      <p>第 {{ basis.evidenceRevision }} 版 · 规则 {{ basis.ruleVersion }} · {{ basis.nodePolicy === '008' ? '008 节点口径' : '原节点口径' }} · 输入 {{ basis.inputId }}</p>
      <p>{{ basis.nodeName || '节点未提供或不可见' }} · {{ { INCLUDED: '纳入', EXCLUDED: '排除', PENDING: '待核' }[basis.state] }}</p>
      <p>计划日 {{ basis.plannedOn || '—' }} · 完成日 {{ basis.completedOn || '—' }} · 逾期 {{ basis.overdueDays }} 天</p>
      <p>原扣 {{ basis.originalDeduction }} 分 · 核定 {{ basis.fixedDeduction == null ? '无' : deduction(basis.fixedDeduction) }} · 实扣 {{ basis.effectiveDeduction }} 分</p>
    </div>
  </details>
</template>

<style scoped>
details { margin-top: 8px; overflow-wrap: anywhere; }
summary { cursor: pointer; }
form { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 8px; }
input { width: 8em; max-width: 100%; }
p { margin: 4px 0; }
</style>
