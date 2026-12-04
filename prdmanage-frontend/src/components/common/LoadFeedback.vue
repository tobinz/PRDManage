<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { usePageReady, useScrollRetention } from '../../composables/usePageReturn'

const props = defineProps<{ loading?: boolean; failure?: string; empty?: boolean; emptyText?: string; preserve?: boolean }>()
defineEmits<{ retry: [] }>()
const settled = ref(false)
const hasContent = ref(false)
watch([() => props.loading, () => props.failure, () => props.empty], ([busy, failed, empty]) => {
  if (busy) return
  settled.value = true
  hasContent.value = !failed && !empty
}, { immediate: true })
const busy = computed(() => Boolean(props.preserve && props.loading))
const holding = computed(() => busy.value && hasContent.value)
const showResult = computed(() => holding.value || (!props.loading && !props.failure && !props.empty))
usePageReady(busy)
useScrollRetention(busy, settled)
</script>
<template>
  <div v-if="loading && !holding" class="load-feedback" role="status">正在加载…</div>
  <div v-else-if="!loading && failure" class="load-feedback">
    <p role="alert">{{ failure }}</p>
    <button type="button" class="button" @click="$emit('retry')">重试</button>
  </div>
  <div v-else-if="!loading && empty" class="load-feedback">{{ emptyText ?? '暂无匹配记录' }}</div>
  <div v-if="showResult && preserve" class="retained-result" :aria-busy="holding"><slot /></div>
  <slot v-else-if="showResult" />
</template>
<style scoped>
.retained-result { display: contents; }
</style>
