<script setup lang="ts">
import { ElOption, ElSelect } from 'element-plus'
import 'element-plus/es/components/select/style/css'
import 'element-plus/es/components/option/style/css'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { performanceApi, type PerformancePeopleFilter, type PerformancePerson } from '../../api/performance'
import { describeError } from '../../composables/useFormFeedback'
import { ownerLimit } from '../overview/useCockpitOwnerTrends'

const props = defineProps<{ label: string; filter: PerformancePeopleFilter; multiple?: boolean }>()
const selected = defineModel<PerformancePerson[]>({ required: true })
const rows = ref<PerformancePerson[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const failure = ref('')
const term = ref('')
const pageSize = 20
let sequence = 0

const options = computed(() => {
  const people = new Map(selected.value.map(person => [person.userId, person]))
  for (const person of rows.value) people.set(person.userId, person)
  return people
})
const selectedIds = computed(() => selected.value.map(person => person.userId))
const reachedLimit = computed(() => props.multiple && selectedIds.value.length >= ownerLimit)
const canLoadMore = computed(() => total.value > page.value * pageSize)

function labelFor(person: PerformancePerson) {
  return [
    person.displayName, person.userNo, person.status === 'DISABLED' && '已停用',
    person.employmentStatus === 'LEFT' && '已离职',
  ].filter(Boolean).join(' · ')
}

async function search(query: string, pageNum = 1) {
  const request = ++sequence
  term.value = query.slice(0, 120)
  loading.value = true
  failure.value = ''
  if (pageNum === 1) {
    page.value = 1
    rows.value = []
    total.value = 0
  }
  try {
    const data = await performanceApi.people({ ...props.filter, q: term.value, pageNum, pageSize })
    if (request !== sequence) return
    rows.value = pageNum === 1 ? data.items : [...rows.value, ...data.items]
    page.value = pageNum
    total.value = data.total
  } catch (error) {
    if (request === sequence) failure.value = describeError(error)
  } finally {
    if (request === sequence) loading.value = false
  }
}

function select(value: string | string[] | undefined) {
  const ids = Array.isArray(value) ? value : value ? [value] : []
  if (props.multiple && ids.length > ownerLimit) return
  selected.value = ids.flatMap(id => {
    const person = options.value.get(id)
    return person ? [person] : []
  })
}

watch(() => props.filter, () => {
  sequence++
  rows.value = []
  total.value = 0
  loading.value = false
  failure.value = ''
})
onScopeDispose(() => { sequence++ })
</script>

<template>
  <ElSelect :model-value="multiple ? selectedIds : selectedIds[0] ?? ''" :aria-label="label" :multiple="multiple"
    :multiple-limit="multiple ? ownerLimit : 0" clearable filterable remote :remote-method="search" :loading="loading"
    placeholder="搜索姓名或账号" no-data-text="没有找到符合条件的人员"
    @visible-change="open => { if (open) void search('') }" @update:model-value="select">
    <ElOption v-for="[id, person] in options" :key="id" :label="labelFor(person)" :value="id"
      :disabled="reachedLimit && !selectedIds.includes(id)" />
    <template v-if="canLoadMore || reachedLimit || failure" #footer>
      <p v-if="failure" role="alert" class="picker-message">{{ failure }}</p>
      <p v-if="reachedLimit" class="picker-message">最多选择 {{ ownerLimit }} 人</p>
      <button v-if="failure || canLoadMore" type="button" class="button" :disabled="loading"
        @click="search(term, canLoadMore ? page + 1 : 1)">{{ failure ? '重试' : '加载更多人员' }}</button>
    </template>
  </ElSelect>
</template>

<style scoped>
.picker-message { margin: 0 0 6px; }
</style>
