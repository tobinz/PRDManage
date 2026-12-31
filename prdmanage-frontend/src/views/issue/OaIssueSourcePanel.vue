<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { issueSyncFor, reasonLabels } from '../../api/oaSync'
import type { IssueDetail } from '../../api/issue'
import OaFieldHistory from '../../components/common/OaFieldHistory.vue'
import { formatTime } from '../../utils/format'

const route = useRoute()
const oaSyncApi = computed(() => issueSyncFor(route.query.workflowType === 'BSCM04'))
defineProps<{ issue: IssueDetail }>()
const fields = {
  DANH: '单号', SHENQRQ: '申请日期', QICR: '起草人', SHENQR: '申请人', YUNWJC: '运维进场',
  YUJJCRQ: '要求完成日期', KEHMC: '客户名称', CHANPXH: '产品型号', YUJWCRQ: '预计完成日期',
  XIANGXMS: '需求／故障描述', XIANGMJB: '项目级别', WENTCLGCS: '指派问题处理工程师', YUNWCL: '运维能自行处理',
  XIUGDM: '修改代码或结构', RENWULX: '任务类型', DINGZHIDJLX: '定制对接类型', CHULIWENT02: '产品型号及版本',
  CHULIWENT03: '处理结果说明', SHIJWCRQ: '实际完成日期', LIUCZT: '归档状态', GUIDRQ: '归档日期',
}

</script>
<template>
  <OaFieldHistory :api="oaSyncApi" :object-id="issue.id">
    <template #summary="{ source }">
      <dl class="record-details">
        <dt>OA 单号</dt><dd class="mono">{{ source.danh }}</dd>
        <dt>同步时间</dt><dd>{{ formatTime(source.syncedAt) }}</dd>
        <dt>客户关联</dt><dd>{{ source.customerName || '未关联' }}</dd>
        <dt>待维护原因</dt><dd>{{ source.pendingReasons.map(reason => reasonLabels[reason]).join('、') || '无' }}</dd>
      </dl>
    </template>
    <template #records="{ source }">
      <details v-for="(row, index) in source.rawRows" :key="index" :open="index === 0">
        <summary>OA 原始记录 {{ index + 1 }} / {{ source.rawRows.length }}</summary>
        <dl class="record-details source-fields">
          <template v-for="(label, key) in fields" :key="key">
            <dt>{{ label }}</dt><dd>{{ row[key] === null || row[key] === undefined || row[key] === '' ? '—' : row[key] }}</dd>
          </template>
        </dl>
      </details>
    </template>
  </OaFieldHistory>
</template>
<style scoped>
details { margin-top: 12px; }
summary { cursor: pointer; font-weight: 600; }
.source-fields { padding: 12px 0; grid-template-columns: minmax(110px, max-content) minmax(0, 1fr); }
dd { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
