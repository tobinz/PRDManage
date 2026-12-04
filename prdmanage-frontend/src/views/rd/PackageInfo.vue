<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import type { TaskPackage } from '../../api/rd'
import RecordLink from '../../components/common/RecordLink.vue'

const props = defineProps<{ item: TaskPackage; from: string }>()
const router = useRouter()
const projectLocation = computed(() => {
  const path = '/rd-projects/' + props.item.projectId
  return router.resolve(props.from).path === path ? null
    : router.resolve({ path, query: { tab: 'tasks', from: props.from } }).fullPath
})
</script>

<template>
  <dl class="record-details">
    <dt>任务包编号</dt><dd class="mono">{{ item.packageNo }}</dd>
    <dt>任务包名称</dt><dd>{{ item.name }}</dd>
    <dt>研发项目</dt><dd><RecordLink :to="projectLocation" :label="item.projectName" /></dd>
    <dt>下达人</dt><dd>{{ item.issuedByName || '—' }}</dd>
    <dt>下达日期</dt><dd>{{ item.issuedOn || '—' }}</dd>
    <dt>截止日期</dt><dd>{{ item.dueDate || '—' }}</dd>
    <dt>任务数</dt><dd>{{ item.taskCount }}</dd>
    <dt>已完成任务</dt><dd>{{ item.completedCount }}</dd>
    <dt>未完成任务</dt><dd>{{ item.uncompletedCount }}</dd>
    <dt>来源说明</dt><dd>{{ item.sourceDescription || '—' }}</dd>
    <dt>包说明</dt><dd>{{ item.description || '—' }}</dd>
  </dl>
</template>
