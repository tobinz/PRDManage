<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { monthlyReview, type ReviewRefreshStatus } from '../../api/monthlyReview'
import { oaInitializationApi, type OaInitializationItem, type OaInitializationProgress } from '../../api/oaSync'
import { supportLabels, type SupportTab } from '../../api/supportTypes'
import { describeError } from '../../composables/useFormFeedback'
import { useSessionStore } from '../../stores/session'
import { isDecimalString, type EntityVersion } from '../../utils/decimalString'
import { ApiError } from '../../utils/http'
import { publicationMessage } from '../performance/review/reviewRefresh'

const session = useSessionStore()
const progress = shallowRef<OaInitializationProgress>()
const review = shallowRef<ReviewRefreshStatus>()
const pending = ref<'read' | 'start'>()
const error = ref('')
const uncertain = ref(false)
const checkingReview = ref(false)
let request: AbortController | undefined
let timer: number | undefined

const reasons = {
  BUSY: '日常同步占用中，结束后可重试',
  CONFIG_INVALID: '配置无效，请检查并保存配置',
  PARTIAL_FAILED: '部分失败',
  STOPPED: '已手动停止',
  INTERRUPTED: '运行中断',
  FAILED: '同步失败',
}
function stateLabel(item: OaInitializationItem) {
  if (item.state === 'RETRYABLE') return item.reasonCode ? reasons[item.reasonCode] : '未完成'
  if (item.state === 'RUNNING' && item.runStatus === 'QUEUED') return '等待运行'
  return { NEW: '尚未启动', RUNNING: '运行中', SUCCEEDED: '成功' }[item.state]
}

const running = computed(() => progress.value?.items.some(item => item.state === 'RUNNING'))
const first = computed(() => progress.value?.items.every(item => item.state === 'NEW'))
const canStart = computed(() => progress.value && !progress.value.complete &&
  progress.value.items.some(item => item.state === 'NEW' || item.state === 'RETRYABLE'))
const reviewMessage = computed(() => {
  const status = review.value
  if (!status || status.month !== status.serverMonth) return ''
  return publicationMessage(status.month, { ...status, cutoffDate: status.live?.cutoffDate ?? null })
})

function versions(data: OaInitializationProgress) {
  const result = Object.fromEntries(data.items.map(item => [item.workflowType, item.version]))
  if (data.items.length !== Object.keys(supportLabels).length ||
      !Object.keys(supportLabels).every(code => isDecimalString(result[code]))) {
    throw new Error('首次全量同步进度不完整，请刷新。')
  }
  return result as Record<SupportTab, EntityVersion>
}

function stop() {
  window.clearTimeout(timer)
  request?.abort()
  checkingReview.value = false
}

async function checkReview(signal: AbortSignal) {
  if (!session.user?.monthlyReviewEnabled || !session.can('PERFORMANCE', 'VIEW')) return
  checkingReview.value = true
  try {
    const data = await monthlyReview.status('current', signal)
    if (signal.aborted) return
    review.value = data
    if (data.live?.state === 'WAITING' || data.live?.state === 'RUNNING') {
      timer = window.setTimeout(() => void checkReview(signal), 5000)
    }
  } catch {
    if (!signal.aborted) review.value = undefined
  } finally {
    if (!signal.aborted) checkingReview.value = false
  }
}

async function update(action: 'read' | 'start') {
  if (pending.value || (action === 'start' && !canStart.value)) return
  stop()
  request = new AbortController()
  const { signal } = request
  pending.value = action
  review.value = undefined
  error.value = ''
  uncertain.value = false
  try {
    let next: OaInitializationProgress
    if (action === 'start' && progress.value) {
      const snapshot = versions(progress.value)
      try {
        next = await oaInitializationApi.start(snapshot, signal)
      } catch (cause) {
        const rejected = cause instanceof ApiError && cause.status >= 400 && cause.status < 500 && cause.status !== 408
        if (signal.aborted || rejected) throw cause
        // Lost response: only observe what the server committed. Never issue a second command.
        uncertain.value = true
        next = await oaInitializationApi.progress(signal)
      }
    } else next = await oaInitializationApi.progress(signal)
    if (signal.aborted) return
    versions(next)
    progress.value = next
    if (running.value) timer = window.setTimeout(() => void update('read'), 2000)
    else if (!first.value) void checkReview(signal)
  } catch (cause) {
    if (signal.aborted) return
    progress.value = undefined
    error.value = describeError(cause)
  } finally {
    if (!signal.aborted) pending.value = undefined
  }
}

onMounted(() => void update('read'))
watch(() => session.user, () => {
  if (session.user?.systemAdmin && session.can('ISSUE', 'VIEW')) void update('read')
})
onBeforeUnmount(stop)
</script>

<template>
  <section class="surface edit-surface initialization" aria-label="首次全量同步">
    <header>
      <h2>首次全量同步</h2>
      <div class="actions">
        <button type="button" class="button" :disabled="!!pending" @click="update('read')">刷新进度</button>
        <button v-if="canStart" type="button" class="button primary" :disabled="!!pending" @click="update('start')">
          {{ pending === 'start' ? '正在提交…' : first ? '启动首次全量同步' : '重试未完成流程' }}
        </button>
      </div>
    </header>
    <p>五类流程均从 OA 全量读取，不传起始日期。同步会更新技术支持、工单和可核算的当月成绩。
      已签字、已批准或已冻结的成绩保持不变，历史月份不回算。</p>
    <p class="muted">重试只启动尚未完成且未运行的流程。日常同步的起始日期和定时计划保持不变。</p>
    <p v-if="uncertain" role="status">提交结果未确认，已重新查询进度。核对结果后再决定是否重试。</p>
    <p v-if="error" class="inline-error" role="alert">{{ error }}</p>
    <p v-else-if="!progress" role="status">正在读取首次全量同步进度…</p>
    <template v-else>
      <p role="status" class="progress">
        <strong v-if="progress.complete">五类首次全量同步已全部完成</strong>
        <strong v-else-if="running">正在同步，进度将自动刷新</strong>
        <strong v-else>已完成 {{ progress.items.filter(item => item.state === 'SUCCEEDED').length }} / {{ progress.items.length }} 类</strong>
      </p>
      <div class="table-scroll">
        <table aria-label="首次全量同步进度">
          <thead><tr>
            <th>流程</th><th>状态</th><th>批次号</th><th>实收行</th><th>已保存行</th><th>已处理项 / 总处理项</th><th>失败项</th>
          </tr></thead>
          <tbody>
            <tr v-for="item in progress.items" :key="item.workflowType">
              <td class="flow">{{ supportLabels[item.workflowType] }}<br><span class="mono muted">{{ item.workflowType }}</span></td>
              <td class="state" :class="{ 'field-error':item.state === 'RETRYABLE' }">{{ stateLabel(item) }}</td>
              <td class="mono">{{ item.runId ?? '—' }}</td>
              <td>{{ item.rawRowCount ?? '—' }}</td>
              <td>{{ item.capturedRowCount ?? '—' }}</td>
              <td>{{ item.processedCount ?? '—' }} / {{ item.totalCount ?? '—' }}</td>
              <td>{{ item.failedCount ?? '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="muted">实收行和已保存行只统计本次 OA 返回的明细。处理项按单据统计，包含本地重放。</p>
      <p v-if="!first && !running" class="review" role="status">
        <strong>当月考核</strong>
        <template v-if="review && reviewMessage">
          {{ review.month }} · {{ review.revision ? '月表版本 ' + review.revision : '暂无已发布版本' }} · {{ reviewMessage }}
        </template>
        <template v-else-if="checkingReview">正在查询核算状态…</template>
        <template v-else>目前无法核实核算状态，请在月度考核中查看。</template>
      </p>
    </template>
  </section>
</template>

<style scoped>
.initialization { min-width: 0; font-size: 14px; }
header { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 12px; }
p + p { margin-top: 5px; }
.progress { margin: 16px 0 8px; }
th, td { padding: 10px; font-variant-numeric: tabular-nums; white-space: nowrap; }
.flow, .state { white-space: normal; overflow-wrap: anywhere; min-width: 84px; max-width: 180px; }
.flow { width: 96px; }
.state { width: 158px; }
.review { background: var(--subtle); border-radius: 6px; padding: 10px 12px; overflow-wrap: anywhere; }
.review strong { margin-inline-end: 6px; }
.table-scroll { margin-bottom: 8px; }
</style>
