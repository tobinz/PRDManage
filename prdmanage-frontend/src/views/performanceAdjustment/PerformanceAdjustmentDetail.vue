<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { performanceAdjustmentApi, type AdjustmentDetail } from '../../api/performanceAdjustment'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import ModalPanel from '../../components/common/ModalPanel.vue'
import PersonDetailDrawer from '../../components/common/PersonDetailDrawer.vue'
import PrivateAttachments from '../../components/common/PrivateAttachments.vue'
import CommentPanel from '../../components/comment/CommentPanel.vue'
import { isDecimalString } from '../../utils/decimalString'
import RecordHeading from '../../components/common/RecordHeading.vue'
import { describeError } from '../../composables/useFormFeedback'
import { useListDrillBack } from '../../composables/useListReturn'
import { usePageReady } from '../../composables/usePageReturn'
import { usePageReturnStore } from '../../stores/pageReturn'
import { useSessionStore } from '../../stores/session'
import { formatTime } from '../../utils/format'
import IssueOverviewDrawer from '../issue/IssueOverviewDrawer.vue'
import PresalesOverviewDrawer from '../presales/PresalesOverviewDrawer.vue'
import RdProjectDrawer from '../rd/RdProjectDrawer.vue'
import { objectBackLabel } from '../rd/presentation'
import {
  adjustmentBusinessLabel, adjustmentListPath, adjustmentModuleLabels, formatAdjustmentScore,
  useAdjustmentDrawers, useAdjustmentRemoval,
} from './presentation'

const route = useRoute()
const router = useRouter()
const pageReturn = usePageReturnStore()
const session = useSessionStore()
const id = route.params.id as string
const source = useListDrillBack()
const from = computed(() => source.value || adjustmentListPath)
const canComment = computed(() => session.can('COMMENT', 'VIEW'))
const showComments = computed(() => canComment.value && route.query.tab === 'comments')
const anchor = isDecimalString(route.query.commentId) ? route.query.commentId : undefined
const row = ref<AdjustmentDetail>()
const loading = ref(true)
const failure = ref('')
const { ids, open, showPerson, showBusiness } = useAdjustmentDrawers()
const { open: deleteOpen, pending: deletingBusy, failure: deleteFailure,
  ask: askToDelete, confirm: confirmDelete } = useAdjustmentRemoval(async () => {
  await pageReturn.returnTo(router, from.value)
})
let active = true
usePageReady(loading)

async function load() {
  loading.value = true
  failure.value = ''
  try {
    const result = await performanceAdjustmentApi.get(id)
    if (active) row.value = result
  } catch (error) {
    if (active) failure.value = describeError(error)
  } finally {
    if (active) loading.value = false
  }
}

onMounted(load)
onScopeDispose(() => { active = false })
</script>

<template>
  <RouterLink class="back-link" :to="from">← {{ objectBackLabel(from, '返回绩效调整') }}</RouterLink>
  <LoadFeedback :loading="loading" :failure="failure" @retry="load">
    <template v-if="row">
      <RecordHeading :title="row.assessmentMonth + ' · ' + row.userName" :number="row.id">
        <template #actions>
          <RouterLink v-if="session.can('PERFORMANCE_ADJUSTMENT', 'EDIT')" class="button primary"
            :to="{ name: 'performance-adjustment-edit', params: { id }, query: { from: route.fullPath } }">编辑</RouterLink>
          <button v-if="session.can('PERFORMANCE_ADJUSTMENT', 'DELETE')" class="button danger-button" type="button"
            @click="askToDelete(row)">删除</button>
        </template>
      </RecordHeading>
      <nav v-if="canComment" class="actions detail-tabs" aria-label="绩效调整详情页签">
        <RouterLink class="button" :class="{ active: !showComments }"
          :to="{ path: route.path, query: { from } }">调整信息</RouterLink>
        <RouterLink class="button" :class="{ active: showComments }"
          :to="{ path: route.path, query: { from, tab: 'comments' } }">评论</RouterLink>
      </nav>
      <CommentPanel v-if="showComments" target="PERFORMANCE_ADJUSTMENT" :target-id="id" :anchor-id="anchor" />
      <section v-else class="surface adjustment-details">
        <dl class="record-details">
          <dt>考核月份</dt><dd class="mono">{{ row.assessmentMonth }}</dd>
          <dt>责任人</dt><dd><button class="text-button" type="button" @click="showPerson(row.userId)">{{ row.userName }}</button></dd>
          <dt>登录账号</dt><dd>{{ row.userNo }}</dd>
          <dt>考核模块</dt><dd>{{ adjustmentModuleLabels[row.moduleType] }}</dd>
          <dt>业务名称</dt><dd>
            <button v-if="row.businessReadable && row.businessId && row.moduleType !== 'OTHER'"
              class="text-button" type="button" @click="showBusiness(row)">{{ adjustmentBusinessLabel(row) }}</button>
            <template v-else>{{ adjustmentBusinessLabel(row) }}</template>
          </dd>
          <dt v-if="row.businessNo">业务编号</dt><dd v-if="row.businessNo" class="mono">{{ row.businessNo }}</dd>
          <dt>绩效扣分</dt><dd class="mono">{{ row.performanceDeduction.toFixed(1) }}</dd>
          <dt>调整分值</dt><dd class="mono">{{ formatAdjustmentScore(row.adjustmentScore) }}</dd>
          <dt>调整后得分</dt><dd class="mono">{{ row.scoreAfterAdjustment.toFixed(1) }}</dd>
          <dt>调整说明</dt><dd>{{ row.description }}</dd>
          <dt>调整人</dt><dd><button class="text-button" type="button" @click="showPerson(row.adjustedBy)">{{ row.adjustedByName }}</button></dd>
          <dt>调整日期</dt><dd class="mono">{{ row.adjustedOn }}</dd>
          <dt>创建时间</dt><dd>{{ formatTime(row.createTime) }}</dd>
          <dt>更新时间</dt><dd>{{ formatTime(row.updateTime) }}</dd>
        </dl>
        <h2>附件</h2>
        <PrivateAttachments v-if="row.attachments.length" v-model="row.attachments" purpose="PERF_ADJUSTMENT_ATTACHMENT" readonly />
        <p v-else class="muted">暂无附件</p>
      </section>
    </template>
  </LoadFeedback>
  <PersonDetailDrawer v-model="open.person" :user-id="ids.person" :from="route.fullPath" />
  <IssueOverviewDrawer v-model="open.ISSUE" :issue-id="ids.ISSUE" :from="route.fullPath" />
  <PresalesOverviewDrawer v-model="open.PRESALES_SUPPORT" :support-id="ids.PRESALES_SUPPORT" :from="route.fullPath" />
  <RdProjectDrawer v-model="open.RD_PROJECT" :project-id="ids.RD_PROJECT" :from="route.fullPath" readonly />
  <ModalPanel v-if="row" v-model="deleteOpen" title="删除绩效调整" :dismissible="!deletingBusy">
    <p>确认删除 {{ row.userName }} 的 {{ row.assessmentMonth }} 绩效调整（{{ formatAdjustmentScore(row.adjustmentScore) }} 分）？</p>
    <p v-if="deleteFailure" class="inline-error" role="alert">{{ deleteFailure }}</p>
    <template #footer>
      <button class="button" type="button" :disabled="deletingBusy" @click="deleteOpen = false">取消</button>
      <button class="button primary" type="button" :disabled="deletingBusy" @click="confirmDelete">确认删除</button>
    </template>
  </ModalPanel>
</template>

<style scoped>
.adjustment-details { padding: 20px; }
.adjustment-details h2 { margin: 20px 0 8px; font-size: 16px; }
.adjustment-details .text-button { max-width: 100%; white-space: normal; overflow-wrap: anywhere; text-align: start; }
.danger-button { color: var(--danger); }
</style>
