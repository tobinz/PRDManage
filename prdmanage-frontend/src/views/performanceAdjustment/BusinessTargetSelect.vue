<script setup lang="ts">
import { computed, onScopeDispose, ref } from 'vue'
import { ElOption, ElSelect } from 'element-plus'
import 'element-plus/es/components/select/style/css'
import 'element-plus/es/components/option/style/css'
import {
  performanceAdjustmentApi, type AdjustmentBusinessModule, type AdjustmentBusinessOption,
} from '../../api/performanceAdjustment'
import { describeError } from '../../composables/useFormFeedback'

const props = defineProps<{ id: string; moduleType: AdjustmentBusinessModule; descriptionId?: string }>()
const model = defineModel<AdjustmentBusinessOption | null>({ required: true })
const loaded = ref<AdjustmentBusinessOption[]>([])
const loading = ref(false)
const failure = ref('')
let sequence = 0

const options = computed(() => {
  const selected = model.value
  return selected && !loaded.value.some(item => item.businessId === selected.businessId)
    ? [selected, ...loaded.value] : loaded.value
})

function label(option: AdjustmentBusinessOption) {
  return option.businessNo ? `${option.businessName} · ${option.businessNo}` : option.businessName
}

async function search(q = '') {
  const request = ++sequence
  loading.value = true
  failure.value = ''
  try {
    const page = await performanceAdjustmentApi.businessOptions({ moduleType: props.moduleType, q: q.trim(), pageSize: 20 })
    if (request === sequence) loaded.value = page.items
  } catch (error) {
    if (request === sequence) {
      loaded.value = []
      failure.value = describeError(error)
    }
  } finally {
    if (request === sequence) loading.value = false
  }
}
onScopeDispose(() => { sequence++ })
</script>

<template>
  <ElSelect :id="id" :model-value="model?.businessId ?? ''" filterable remote clearable
    :loading="loading" :remote-method="search" :aria-describedby="descriptionId"
    :no-data-text="failure || '没有匹配的业务记录'" placeholder="搜索业务名称或编号"
    popper-class="performance-business-options"
    @visible-change="visible => { if (visible) void search() }"
    @update:model-value="value => { model = options.find(option => option.businessId === value) ?? null }">
    <ElOption v-for="option in options" :key="option.businessId" :value="option.businessId" :label="label(option)" />
  </ElSelect>
</template>

<style scoped>
:global(.performance-business-options .el-select-dropdown__item) {
  height: auto;
  line-height: 1.4;
  max-width: min(550px, 80vw);
  overflow-wrap: anywhere;
  padding-block: 8px;
  white-space: normal;
}
</style>
