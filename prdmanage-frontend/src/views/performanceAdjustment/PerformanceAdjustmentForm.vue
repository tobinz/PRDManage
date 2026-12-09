<script setup lang="ts">
import { computed, onMounted, onScopeDispose, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  performanceAdjustmentApi, type AdjustmentBusinessOption, type AdjustmentKey, type AdjustmentLookup,
  type AdjustmentDetail, type AdjustmentModuleType, type AdjustmentRow, type AdjustmentWrite, type WizardCandidate,
} from '../../api/performanceAdjustment'
import type { PrivateFile } from '../../api/file'
import FormField from '../../components/common/FormField.vue'
import LoadFeedback from '../../components/common/LoadFeedback.vue'
import PersonSelect from '../../components/common/PersonSelect.vue'
import PrivateAttachments from '../../components/common/PrivateAttachments.vue'
import { describeError, useFormFeedback } from '../../composables/useFormFeedback'
import { useListDrillBack } from '../../composables/useListReturn'
import { useNotice } from '../../composables/useNotice'
import { usePageReturnStore } from '../../stores/pageReturn'
import { useSessionStore } from '../../stores/session'
import type { EntityId } from '../../utils/decimalString'
import { ApiError } from '../../utils/http'
import IssueOverviewDrawer from '../issue/IssueOverviewDrawer.vue'
import PresalesOverviewDrawer from '../presales/PresalesOverviewDrawer.vue'
import RdProjectDrawer from '../rd/RdProjectDrawer.vue'
import { idFrom, objectBackLabel } from '../rd/presentation'
import AdjustmentUserMonthPanel from './AdjustmentUserMonthPanel.vue'
import AdjustmentWizardStep3 from './AdjustmentWizardStep3.vue'
import BusinessTargetSelect from './BusinessTargetSelect.vue'
import {
  adjustmentListPath, adjustmentModuleLabels, adjustmentMonthInput, adjustmentMonthPattern, compactAdjustmentMonth,
  useAdjustmentDrawers,
} from './presentation'

const route = useRoute()
const router = useRouter()
const pageReturn = usePageReturnStore()
const session = useSessionStore()
const id = route.params.id as string | undefined
const locked = route.query.step === '4'
const regular = Boolean(id) && !locked
const wizard = !regular && !locked
const source = useListDrillBack()
const from = computed(() => {
  const path = source.value.split('?')[0]
  if (path === '/performance' || path === adjustmentListPath || (id && path === `${adjustmentListPath}/${id}`)) return source.value
  return id ? `${adjustmentListPath}/${id}` : adjustmentListPath
})
const { pending, failure, fields, submit } = useFormFeedback()
const { notify } = useNotice()
const initialMonth = new Intl.DateTimeFormat('sv-SE', {
  year: 'numeric', month: '2-digit', timeZone: 'Asia/Shanghai',
}).format()
const draft = reactive({
  assessmentMonth: initialMonth,
  moduleType: 'ISSUE' as AdjustmentModuleType,
  userId: null as EntityId | null,
  adjustmentScore: '' as number | '',
  description: '',
})
const record = ref<AdjustmentDetail>()
const attachments = ref<PrivateFile[]>([])
const attachmentBusy = ref(false)
const business = ref<AdjustmentBusinessOption | null>(null)
const step = ref<1 | 2 | 3 | 4>(locked ? 4 : 1)
const candidate = ref<WizardCandidate | null>(null)
const context = ref<AdjustmentLookup>()
const loading = ref(regular || locked)
const loadError = ref('')
const { ids, open, showTarget } = useAdjustmentDrawers()
let generation = 0
const stages = [
  { value: 1, label: '考核月份与模块' }, { value: 2, label: '考核人员' },
  { value: 3, label: '关联事项' }, { value: 4, label: '调整分值与原因' },
]
const visibleStages = computed(() => draft.moduleType === 'OTHER' ? stages.filter(stage => stage.value !== 3) : stages)
const currentRecord = computed(() => regular ? record.value : context.value?.existing ?? undefined)
const canSave = computed(() => !loading.value && !attachmentBusy.value && (regular ? !!record.value : !!context.value
  && session.can('PERFORMANCE_ADJUSTMENT', currentRecord.value ? 'EDIT' : 'CREATE')))
const canAdvance = computed(() => {
  if (step.value === 1) return adjustmentMonthPattern.test(draft.assessmentMonth)
  if (step.value === 2) return !!draft.userId
  return !!candidate.value
})
const owners = computed(() => business.value?.owners ?? [])
const chooseMember = computed({
  get: () => owners.value.some(owner => owner.userId === draft.userId) ? draft.userId ?? '' : '',
  set: (id: string) => { draft.userId = id || null },
})
const personSeed = computed(() => {
  const candidate = owners.value.find(owner => owner.userId === draft.userId)
  if (candidate) return { ...candidate, departmentName: candidate.departmentName ?? '' }
  const current = record.value
  if (current && current.userId === draft.userId) {
    return { userId: current.userId, displayName: current.userName, userNo: current.userNo, departmentName: '' }
  }
})

function changeModule(value: AdjustmentModuleType) {
  draft.moduleType = value
  if (regular) {
    draft.userId = null
    business.value = null
  }
}

function selectBusiness(value: AdjustmentBusinessOption | null) {
  business.value = value
  draft.userId = (draft.moduleType === 'RD_PROJECT' ? value?.managerId : value?.owners[0]?.userId) ?? null
}

async function readBusiness(current: AdjustmentRow) {
  if (current.moduleType === 'OTHER' || !current.businessReadable || !current.businessId) return null
  try {
    const page = await performanceAdjustmentApi.businessOptions({
      moduleType: current.moduleType, businessId: current.businessId,
    })
    return page.items[0] ?? null
  } catch (error) {
    if (error instanceof ApiError && (error.status === 403 || error.status === 404)) return null
    throw error
  }
}

async function loadRegular() {
  if (!id) return
  const request = ++generation
  loading.value = true
  loadError.value = ''
  try {
    const current = await performanceAdjustmentApi.get(id)
    const linked = await readBusiness(current)
    if (request !== generation) return
    record.value = current
    attachments.value = [...current.attachments]
    business.value = linked
    draft.assessmentMonth = adjustmentMonthInput(current.assessmentMonth)
    draft.moduleType = current.moduleType
    draft.userId = current.userId
    draft.adjustmentScore = current.adjustmentScore
    draft.description = current.description
  } catch (error) {
    if (request === generation) loadError.value = describeError(error)
  } finally {
    if (request === generation) loading.value = false
  }
}

async function lockedKey(): Promise<AdjustmentKey> {
  if (id) {
    const { assessmentMonth, moduleType, businessId, userId } = await performanceAdjustmentApi.get(id)
    if (moduleType === 'ISSUE' && businessId) return { assessmentMonth, moduleType, businessId, userId }
  } else {
    const { month, moduleType } = route.query
    const userId = idFrom(route.query.userId)
    const businessId = idFrom(route.query.businessId)
    if (typeof month === 'string' && adjustmentMonthPattern.test(month) && moduleType === 'ISSUE' && userId && businessId) {
      return { assessmentMonth: month, moduleType, userId, businessId }
    }
  }
  throw new Error('考核月份、人员或工单信息无效，请返回考核得分明细重新打开')
}

async function loadStep4() {
  const request = ++generation
  loading.value = true
  loadError.value = ''
  context.value = undefined
  attachments.value = []
  try {
    const key = locked ? await lockedKey() : wizardKey()
    if (!key) throw new Error('请选择考核人员和关联事项')
    const result = await performanceAdjustmentApi.lookup(key)
    if (request !== generation) return
    if (locked && id && result.existing?.id !== id) throw new Error('绩效调整已变更，请返回考核得分明细并刷新')
    context.value = result
    attachments.value = [...(result.existing?.attachments ?? [])]
    draft.adjustmentScore = result.existing?.adjustmentScore ?? ''
    draft.description = result.existing?.description ?? ''
  } catch (error) {
    if (request === generation) loadError.value = describeError(error)
  } finally {
    if (request === generation) loading.value = false
  }
}

function wizardKey(): AdjustmentKey | undefined {
  const { assessmentMonth, moduleType, userId } = draft
  const businessId = moduleType === 'OTHER' ? null : candidate.value?.businessId ?? null
  if (!userId || (moduleType !== 'OTHER' && !businessId)) return
  return { assessmentMonth, moduleType, userId, businessId }
}

function clearFeedback() {
  fields.value = {}
  failure.value = ''
}

function previous() {
  clearFeedback()
  if (step.value === 4) {
    generation++
    loading.value = false
    context.value = undefined
    attachments.value = []
    step.value = draft.moduleType === 'OTHER' ? 2 : 3
  } else if (step.value === 3) {
    candidate.value = null
    step.value = 2
  } else if (step.value === 2) step.value = 1
}

function proceed() {
  if (regular || step.value === 4) return save()
  if (!canAdvance.value) return
  clearFeedback()
  if (step.value === 1) step.value = 2
  else if (step.value === 2 && draft.moduleType !== 'OTHER') step.value = 3
  else {
    step.value = 4
    void loadStep4()
  }
}

function validate(): AdjustmentWrite | undefined {
  const problems: Record<string, string> = {}
  const score = draft.adjustmentScore
  const description = draft.description.trim()
  const key = regular ? validateRegularKey(problems) : context.value
  if (typeof score !== 'number' || !/^-?\d{1,3}(?:\.\d)?$/.test(String(score)) || score === 0) {
    problems.adjustmentScore = '请输入 -999.9 至 999.9 之间的非零分值，最多一位小数'
  }
  if (!description) problems.description = '请输入调整说明'
  fields.value = problems
  failure.value = ''
  if (Object.keys(problems).length || !key || typeof score !== 'number') return
  return {
    assessmentMonth: compactAdjustmentMonth(key.assessmentMonth), moduleType: key.moduleType,
    businessId: key.businessId, userId: key.userId, adjustmentScore: score, description,
    attachmentFileIds: attachments.value.map(file => file.fileId),
  }
}

function validateRegularKey(problems: Record<string, string>): AdjustmentKey | undefined {
  const { assessmentMonth, moduleType, userId } = draft
  if (!adjustmentMonthPattern.test(assessmentMonth)) problems.assessmentMonth = '请选择有效的考核月份'
  if (moduleType !== 'OTHER' && !business.value) problems.businessId = '请选择关联业务'
  if (!userId || (moduleType !== 'RD_PROJECT' && owners.value.length > 0
    && !owners.value.some(owner => owner.userId === userId))) problems.userId = '请选择责任人'
  if (userId) return { assessmentMonth, moduleType, businessId: business.value?.businessId ?? null, userId }
}

function save() {
  if (pending.value || !canSave.value) return
  const data = validate()
  if (!data) return
  const current = currentRecord.value
  const request = generation
  return submit(async () => {
    if (current) await performanceAdjustmentApi.update(current.id, { ...data, version: current.version })
    else await performanceAdjustmentApi.create(data)
    if (request !== generation) return
    notify('绩效调整已保存')
    await pageReturn.returnTo(router, from.value)
  })
}

if (wizard) watch([() => draft.assessmentMonth, () => draft.moduleType, () => draft.userId], () => {
  candidate.value = null
  context.value = undefined
  attachments.value = []
  clearFeedback()
})
onMounted(() => {
  if (regular) void loadRegular()
  else if (locked) void loadStep4()
})
onScopeDispose(() => { generation++ })
</script>

<template>
  <RouterLink class="back-link" :to="from">← {{ objectBackLabel(from, '返回绩效调整') }}</RouterLink>
  <section class="surface edit-surface" :class="{ 'wizard-surface': wizard && (step === 2 || step === 3) }">
    <ol v-if="wizard" class="adjustment-stages" aria-label="绩效调整步骤">
      <li v-for="stage in visibleStages" :key="stage.value" :aria-current="step === stage.value ? 'step' : undefined">
        {{ stage.label }}
      </li>
    </ol>
    <LoadFeedback :loading="regular && loading" :failure="regular ? loadError : ''" @retry="loadRegular">
      <form @submit.prevent="proceed">
        <fieldset class="adjustment-fields" :disabled="pending">
          <div v-if="regular || step === 1" class="form-grid">
            <FormField label="考核月份" required :error="fields.assessmentMonth" v-slot="{ id: field, descriptionId }">
              <input :id="field" v-model="draft.assessmentMonth" type="month" min="1000-01" max="9999-12"
                :aria-describedby="descriptionId" required />
            </FormField>
            <FormField label="考核模块" required :error="fields.moduleType" v-slot="{ id: field, descriptionId }">
              <select :id="field" :value="draft.moduleType" :aria-describedby="descriptionId"
                @change="changeModule(($event.target as HTMLSelectElement).value as AdjustmentModuleType)">
                <option v-for="(label, value) in adjustmentModuleLabels" :key="value" :value="value">{{ label }}</option>
              </select>
            </FormField>
            <FormField v-if="regular && draft.moduleType !== 'OTHER'" label="关联业务" required wide :error="fields.businessId"
              :hint="record?.businessId && !business ? '原关联业务不可选，请重新选择关联业务。' : undefined"
              v-slot="{ id: field, descriptionId }">
              <BusinessTargetSelect :key="draft.moduleType" :id="field" :module-type="draft.moduleType"
                :model-value="business" :description-id="descriptionId" @update:model-value="selectBusiness" />
            </FormField>
            <FormField v-if="regular && draft.moduleType === 'RD_PROJECT' && owners.length" label="项目成员" v-slot="{ id: field }">
              <select :id="field" v-model="chooseMember">
                <option value="">选择项目成员</option>
                <option v-for="owner in owners" :key="owner.userId" :value="owner.userId">
                  {{ owner.displayName }} · {{ owner.userNo }}
                </option>
              </select>
            </FormField>
            <FormField v-if="regular" label="责任人" required :error="fields.userId" v-slot="{ id: field, descriptionId }">
              <select v-if="draft.moduleType !== 'RD_PROJECT' && owners.length" :id="field" v-model="draft.userId"
                :aria-describedby="descriptionId" required>
                <option :value="null">请选择责任人</option>
                <option v-for="owner in owners" :key="owner.userId" :value="owner.userId">
                  {{ owner.displayName }} · {{ owner.userNo }}
                </option>
              </select>
              <PersonSelect v-else :id="field" v-model="draft.userId" :seed="personSeed" :description-id="descriptionId" />
            </FormField>
          </div>
          <div v-if="wizard && step === 2">
            <FormField class="wizard-person" label="考核人员" required :error="fields.userId" v-slot="{ id: field, descriptionId }">
              <PersonSelect :id="field" v-model="draft.userId" :description-id="descriptionId" include-inactive />
            </FormField>
            <AdjustmentUserMonthPanel v-if="draft.userId" :key="draft.userId" :assessment-month="draft.assessmentMonth"
              :user-id="draft.userId" @business="showTarget" />
          </div>
          <AdjustmentWizardStep3 v-if="wizard && step >= 3 && draft.userId && draft.moduleType !== 'OTHER'"
            v-show="step === 3" v-model="candidate" :assessment-month="draft.assessmentMonth" :module-type="draft.moduleType"
            :user-id="draft.userId" @business="showTarget" />
          <LoadFeedback v-if="!regular && step === 4" :loading="loading" :failure="loadError" @retry="loadStep4">
            <dl v-if="context" class="record-details adjustment-context">
              <dt>考核月份</dt><dd class="mono">{{ adjustmentMonthInput(context.assessmentMonth) }}</dd>
              <dt>考核模块</dt><dd>{{ adjustmentModuleLabels[context.moduleType] }}</dd>
              <dt>考核人员</dt><dd>{{ context.userName }} · {{ context.userNo }}</dd>
              <dt v-if="context.businessId">关联业务</dt><dd v-if="context.businessId">{{ context.businessNo }} · {{ context.businessName }}</dd>
            </dl>
          </LoadFeedback>
          <div v-if="regular || (step === 4 && context)" class="form-grid score-fields">
            <FormField label="调整分值" required :error="fields.adjustmentScore"
              hint="正数加分，负数扣分。允许一位小数。" v-slot="{ id: field, descriptionId }">
              <input :id="field" v-model="draft.adjustmentScore" type="number" step="0.1" min="-999.9" max="999.9"
                :aria-describedby="descriptionId" required />
            </FormField>
            <FormField :label="regular ? '调整说明' : '调整原因'" required wide :error="fields.description" v-slot="{ id: field, descriptionId }">
              <textarea :id="field" v-model="draft.description" rows="4" :aria-describedby="descriptionId" required />
            </FormField>
          </div>
          <section v-if="regular || (step === 4 && context)" class="adjustment-attachments">
            <h2>附件</h2>
            <PrivateAttachments v-model="attachments" purpose="PERF_ADJUSTMENT_ATTACHMENT"
              :readonly="!regular && !session.can('PERFORMANCE_ADJUSTMENT', currentRecord ? 'EDIT' : 'CREATE')"
              @busy="attachmentBusy = $event" />
          </section>
        </fieldset>
        <p v-if="failure" class="inline-error" role="alert">{{ failure }}</p>
        <p v-if="!regular && context?.existing && !session.can('PERFORMANCE_ADJUSTMENT', 'EDIT')"
          class="inline-error" role="status">该组合已有绩效调整记录，当前账号没有编辑权限。</p>
        <div class="actions form-actions">
          <button class="button" type="button" :disabled="pending" @click="pageReturn.returnTo(router, from)">取消</button>
          <button v-if="wizard && step > 1" class="button" type="button" :disabled="pending || attachmentBusy" @click="previous">上一步</button>
          <button v-if="wizard && step < 4" class="button primary" type="submit" :disabled="!canAdvance">下一步</button>
          <button v-else class="button primary" type="submit" :disabled="pending || !canSave">{{ pending ? '正在保存…' : '保存' }}</button>
        </div>
      </form>
    </LoadFeedback>
  </section>
  <IssueOverviewDrawer v-model="open.ISSUE" :issue-id="ids.ISSUE" />
  <PresalesOverviewDrawer v-model="open.PRESALES_SUPPORT" :support-id="ids.PRESALES_SUPPORT" />
  <RdProjectDrawer v-model="open.RD_PROJECT" :project-id="ids.RD_PROJECT" readonly />
</template>

<style scoped>
.adjustment-fields { min-width: 0; border: none; margin: 0; padding: 0; }
.adjustment-fields :deep(.el-select) { width: 100%; }
.wizard-surface { max-width: 1280px; }
.adjustment-stages { display: flex; flex-wrap: wrap; gap: 8px 24px; margin: 0 0 20px; padding: 0 0 8px; list-style: none; border-bottom: 1px solid var(--border); }
.adjustment-stages li { color: var(--muted); }
.adjustment-stages li[aria-current='step'] { color: var(--accent); font-weight: 650; }
.wizard-person { max-width: 420px; }
.adjustment-context { padding: 12px; margin: 0; background: var(--subtle); border: 1px solid var(--border); border-radius: 5px; }
.adjustment-context dd { overflow-wrap: anywhere; }
.score-fields { margin-top: 16px; }
.adjustment-attachments h2 { margin: 16px 0 8px; font-size: 16px; }
</style>
