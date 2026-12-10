<script setup lang="ts">
import type { AdjustmentDetail } from '../../api/performanceAdjustment'
import PrivateAttachments from '../../components/common/PrivateAttachments.vue'
import type { EntityId } from '../../utils/decimalString'
import { formatTime } from '../../utils/format'
import { adjustmentBusinessLabel, adjustmentModuleLabels, formatAdjustmentScore } from './presentation'

defineProps<{ row: AdjustmentDetail; interactive?: boolean }>()
defineEmits<{ person: [id: EntityId]; business: [row: AdjustmentDetail] }>()
</script>

<template>
  <dl class="record-details">
    <dt>考核月份</dt><dd class="mono">{{ row.assessmentMonth }}</dd>
    <dt>责任人</dt><dd>
      <button v-if="interactive" class="text-button" type="button" @click="$emit('person', row.userId)">{{ row.userName }}</button>
      <template v-else>{{ row.userName }}</template>
    </dd>
    <dt>登录账号</dt><dd>{{ row.userNo }}</dd>
    <dt>考核模块</dt><dd>{{ adjustmentModuleLabels[row.moduleType] }}</dd>
    <dt>业务名称</dt><dd>
      <button v-if="interactive && row.businessReadable && row.businessId && row.moduleType !== 'OTHER'"
        class="text-button" type="button" @click="$emit('business', row)">{{ adjustmentBusinessLabel(row) }}</button>
      <template v-else>{{ adjustmentBusinessLabel(row) }}</template>
    </dd>
    <dt v-if="row.businessNo">业务编号</dt><dd v-if="row.businessNo" class="mono">{{ row.businessNo }}</dd>
    <dt>绩效扣分</dt><dd class="mono">{{ row.performanceDeduction.toFixed(1) }}</dd>
    <dt>调整分值</dt><dd class="mono">{{ formatAdjustmentScore(row.adjustmentScore) }}</dd>
    <dt>调整后得分</dt><dd class="mono">{{ row.scoreAfterAdjustment.toFixed(1) }}</dd>
    <dt>调整说明</dt><dd>{{ row.description }}</dd>
    <dt>调整人</dt><dd>
      <button v-if="interactive" class="text-button" type="button" @click="$emit('person', row.adjustedBy)">{{ row.adjustedByName }}</button>
      <template v-else>{{ row.adjustedByName }}</template>
    </dd>
    <dt>调整日期</dt><dd class="mono">{{ row.adjustedOn }}</dd>
    <dt>创建时间</dt><dd>{{ formatTime(row.createTime) }}</dd>
    <dt>更新时间</dt><dd>{{ formatTime(row.updateTime) }}</dd>
  </dl>
  <h2>附件</h2>
  <PrivateAttachments v-if="row.attachments.length" :model-value="row.attachments" purpose="PERF_ADJUSTMENT_ATTACHMENT" readonly />
  <p v-else class="muted">暂无附件</p>
</template>

<style scoped>
h2 { margin: 20px 0 8px; font-size: 16px; }
.text-button { max-width: 100%; white-space: normal; overflow-wrap: anywhere; text-align: start; }
</style>
