import { ref, shallowRef, watch } from 'vue'
import { describeError } from '../../composables/useFormFeedback'

export function useDrawerDetails<Selection, Record>(
  selection: () => Selection | null,
  read: (key: Selection, signal: AbortSignal) => Promise<Record>,
) {
  const record = shallowRef<Record>()
  const loading = ref(false)
  const failure = ref('')
  const revision = ref(0)

  watch([selection, revision], async ([selected], _, onCleanup) => {
    record.value = undefined
    loading.value = selected !== null
    failure.value = ''
    if (selected === null) return

    const controller = new AbortController()
    onCleanup(() => controller.abort())
    try {
      const result = await read(selected, controller.signal)
      if (!controller.signal.aborted) record.value = result
    } catch (error) {
      if (!controller.signal.aborted) failure.value = describeError(error)
    } finally {
      if (!controller.signal.aborted) loading.value = false
    }
  }, { immediate: true })

  return { record, loading, failure, retry: () => { revision.value++ } }
}
