import { nextTick, onScopeDispose, ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'
import { useRoute } from 'vue-router'
import { onScrollIntent, usePageReturnStore, type PageDrawer } from '../stores/pageReturn'
import { describeError } from './useFormFeedback'

export { notifyPageScrollIntent } from '../stores/pageReturn'

export function usePageReturn(key: string, type: string, capture: () => Omit<PageDrawer, 'key' | 'type'> | undefined,
  restore: (drawer: PageDrawer) => void) {
  const store = usePageReturnStore()
  const unregister = store.registerDrawer(Symbol(key), {
    capture: () => {
      const drawer = capture()
      return drawer && { ...drawer, key, type }
    },
    restore: drawer => {
      if (drawer.key === key && drawer.type === type) restore(drawer)
    },
  })
  onScopeDispose(unregister)
}

export function useDrawerReturn(key: string, type: string, open: Ref<boolean>, id: MaybeRefOrGetter<string | null>) {
  const restored = ref<string>()
  watch(() => toValue(id), () => { restored.value = undefined })
  watch(open, value => { if (!value) restored.value = undefined })
  usePageReturn(key, type, () => {
    const selection = restored.value ?? toValue(id)
    return open.value && selection ? { id: selection } : undefined
  }, drawer => {
    restored.value = drawer.id
    open.value = true
  })
  return () => restored.value ?? toValue(id)
}

export function useRecordDrawerReturn<T extends { id: string }>(
  key: string, type: string, open: Ref<boolean>, selected: Ref<T | undefined>,
  read: (id: string, context: string[]) => Promise<T>, describe?: (row: T) => string[],
) {
  let restored: PageDrawer | undefined
  const loading = ref(false)
  const failure = ref('')
  let generation = 0

  async function reload() {
    if (!restored) return
    const request = ++generation
    loading.value = true
    failure.value = ''
    try {
      const row = await read(restored.id, restored.context ?? [])
      if (request === generation) selected.value = row
    } catch (error) {
      if (request === generation) failure.value = describeError(error)
    } finally {
      if (request === generation) loading.value = false
    }
  }

  usePageReturn(key, type, () => {
    if (!open.value) return
    const row = selected.value
    return row ? { id: row.id, context: describe?.(row) } : restored
  }, drawer => {
    selected.value = undefined
    restored = drawer
    open.value = true
    void reload()
  })
  watch(open, value => {
    if (value) return
    generation++
    restored = undefined
    loading.value = false
    failure.value = ''
  })
  onScopeDispose(() => { generation++ })
  return { loading, failure, reload }
}

export function usePageReady(loading: MaybeRefOrGetter<boolean>) {
  const store = usePageReturnStore()
  const key = Symbol('page result')
  watch(() => toValue(loading), busy => store.markLoading(key, busy), { immediate: true, flush: 'post' })
  onScopeDispose(() => store.markLoading(key, false))
}

export function useScrollRetention(loading: MaybeRefOrGetter<boolean>, enabled: MaybeRefOrGetter<boolean> = true) {
  const route = useRoute()
  const store = usePageReturnStore()
  let previous: { top: number; left: number; path: string } | undefined
  let stop: (() => void) | undefined
  function clear() {
    previous = undefined
    stop?.()
    stop = undefined
  }
  watch(() => toValue(loading), busy => {
    if (!toValue(enabled)) return
    if (busy && !store.preserves(route.fullPath)) {
      clear()
      previous = { top: window.scrollY, left: window.scrollX, path: route.fullPath }
      stop = onScrollIntent(clear)
    } else if (!busy && previous) {
      const saved = previous
      void nextTick(() => requestAnimationFrame(() => {
        if (previous !== saved) return
        if (route.fullPath === saved.path && !store.preserves(saved.path)) {
          const root = document.scrollingElement ?? document.documentElement
          window.scrollTo({ left: saved.left, top: Math.min(saved.top, root.scrollHeight - root.clientHeight), behavior: 'instant' })
        }
        clear()
      }))
    }
  })
  onScopeDispose(clear)
}
