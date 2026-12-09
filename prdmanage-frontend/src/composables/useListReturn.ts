import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { resolvePageSource, usePageReturnStore } from '../stores/pageReturn'

const returnableLists = new Set([
  'workspace', 'cockpit', 'analytics', 'performance', 'performance-adjustments', 'issues', 'presales-supports', 'tasks',
])
const connectedViews = new Set([
  'rd-projects', 'rd-project-detail', 'integration-projects', 'integration-project-detail', 'integration-tasks',
  'products', 'hardware-product-detail', 'software-product-detail', 'device-models', 'device-model-detail',
  'performance-adjustment-detail',
])

export function useListDrillBack() {
  const route = useRoute()
  const router = useRouter()
  const pageReturn = usePageReturnStore()
  return computed(() => {
    const from = resolvePageSource(router, route.query.from)
    if (!from || from === route.fullPath) return ''
    const source = router.resolve(from)
    const name = String(source.name ?? '')
    if (returnableLists.has(name)) return from
    const known = connectedViews.has(name) || (source.meta.admin && /^\/system\//.test(source.path))
    return known && pageReturn.incoming() === from ? from : ''
  })
}

export function useListReturn() {
  return usePageReturnStore().isRestoring(useRoute().fullPath)
}
