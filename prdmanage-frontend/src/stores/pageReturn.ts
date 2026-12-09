import { defineStore } from 'pinia'
import { nextTick } from 'vue'
import type { RouteLocationNormalized, Router } from 'vue-router'
import { isDecimalString } from '../utils/decimalString'

export interface PageDrawer {
  key: string
  type: string
  id: string
  context?: string[]
}

interface Coordinates { left: number; top: number }

interface Snapshot {
  source: string
  visit: number
  position: Coordinates
  drawers: PageDrawer[]
  expires: number
}

interface DrawerRegistration {
  capture: () => PageDrawer | undefined
  restore: (drawer: PageDrawer) => void
}

interface Restoration {
  path: string
  position?: Coordinates
  drawers: PageDrawer[]
}

interface Arrival {
  snapshot: Snapshot
  ordinary: boolean
  explicit: boolean
  historyMove: boolean
  related: boolean
}

const TTL = 30 * 60_000
const LIMIT = 24
const HISTORY_LIMIT = 64
const SCROLL_KEYS = new Set(['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Home', 'End', ' '])
const PAGE_SCROLL_INTENT = 'prdmanage-page-scroll-intent'

function position(): Coordinates {
  return { left: window.scrollX, top: window.scrollY }
}

function scrollTo(target: Coordinates) {
  const root = document.scrollingElement ?? document.documentElement
  window.scrollTo({
    left: Math.min(target.left, Math.max(0, root.scrollWidth - root.clientWidth)),
    top: Math.min(target.top, Math.max(0, root.scrollHeight - root.clientHeight)),
    behavior: 'instant',
  })
}

function sameView(to: RouteLocationNormalized, from: RouteLocationNormalized) {
  if (to.path !== from.path || to.query.commentId !== from.query.commentId) return false
  if (to.name !== 'cockpit') return true
  const alerts = (route: RouteLocationNormalized) => route.query.view === 'alerts' || route.query.tab === 'alerts'
  return alerts(to) === alerts(from)
}

function fixedSource(to: RouteLocationNormalized, from: RouteLocationNormalized) {
  return /^\/system\/(?:users|departments|roles|dictionaries(?:\/\d+\/items)?)$/.test(from.path)
    && /^\d+$/.test(to.path.slice(from.path.length + 1))
    && to.path.startsWith(from.path + '/')
}

export function notifyPageScrollIntent() {
  window.dispatchEvent(new Event(PAGE_SCROLL_INTENT))
}

export function onScrollIntent(cancel: () => void) {
  const handlers = new AbortController()
  const options = { capture: true, passive: true, signal: handlers.signal }
  window.addEventListener('wheel', cancel, options)
  window.addEventListener('touchmove', cancel, options)
  window.addEventListener(PAGE_SCROLL_INTENT, cancel, options)
  window.addEventListener('keydown', event => {
    if (event.target instanceof Element && event.target.closest('input, textarea, select, button, [contenteditable]')) return
    if (SCROLL_KEYS.has(event.key)) cancel()
  }, options)
  window.addEventListener('pointerdown', event => {
    const { clientWidth, clientHeight } = document.documentElement
    if (event.clientX >= clientWidth || event.clientY >= clientHeight) cancel()
  }, options)
  return () => handlers.abort()
}

export const usePageReturnStore = defineStore('pageReturn', () => {
  const snapshots = new Map<number, Snapshot>()
  const historyVisits = new Map<number, number>()
  const drawers = new Map<symbol, DrawerRegistration>()
  const loading = new Set<symbol>()
  let visit = 0
  let serial = 0
  let path = ''
  let retainedListPath = ''
  let pending: Restoration | undefined
  let explicitReturn: { from: string; to: string } | undefined
  let stop: (() => void) | undefined
  let frame = 0
  let layout = 0

  function finish() {
    pending = undefined
    stop?.()
    stop = undefined
    cancelAnimationFrame(frame)
    layout++
  }

  function schedule() {
    cancelAnimationFrame(frame)
    const generation = ++layout
    if (!pending || loading.size) return
    void nextTick(() => {
      if (generation !== layout) return
      frame = requestAnimationFrame(() => {
        if (!pending || loading.size || path !== pending.path) return
        const current = pending
        const selections = current.drawers.splice(0)
        for (const registration of drawers.values()) for (const drawer of selections) registration.restore(drawer)
        if (current.position) scrollTo(current.position)
        void nextTick(() => {
          if (pending !== current || generation !== layout) return
          frame = requestAnimationFrame(() => {
            if (pending !== current || generation !== layout) return
            if (current.position) scrollTo(current.position)
            finish()
          })
        })
      })
    })
  }

  function restore(state: Restoration) {
    finish()
    pending = state
    stop = onScrollIntent(() => { state.position = undefined })
    schedule()
  }

  function markLoading(key: symbol, busy: boolean) {
    if (loading.has(key) === busy) return
    if (busy) loading.add(key)
    else loading.delete(key)
    schedule()
  }

  function registerDrawer(key: symbol, registration: DrawerRegistration) {
    drawers.set(key, registration)
    return () => { drawers.delete(key) }
  }

  function capture(source: string): Snapshot {
    const active = [...drawers.values()].flatMap(({ capture }) => {
      const drawer = capture()
      return drawer && drawer.id !== '0' && isDecimalString(drawer.id) ? [drawer] : []
    })
    return { source, visit, position: position(), drawers: active, expires: Date.now() + TTL }
  }

  function incoming() {
    const snapshot = snapshots.get(visit)
    return snapshot && snapshot.expires > Date.now() ? snapshot.source : undefined
  }

  async function returnTo(router: Router, target: string) {
    const to = resolvePageSource(router, target)
    if (!to) return
    const departure = { from: router.currentRoute.value.fullPath, to }
    explicitReturn = departure
    try {
      await router.push(to)
    } finally {
      if (explicitReturn === departure) explicitReturn = undefined
    }
  }

  function rememberVisit(index: number) {
    if (!Number.isInteger(index)) return
    historyVisits.delete(index)
    historyVisits.set(index, visit)
    if (historyVisits.size > HISTORY_LIMIT) historyVisits.delete(historyVisits.keys().next().value!)
  }

  function enter(to: RouteLocationNormalized, from: RouteLocationNormalized, arrival: Arrival) {
    const { snapshot, ordinary, explicit, historyMove, related } = arrival
    const historyIndex = window.history.state?.position
    finish()
    path = to.fullPath
    retainedListPath = ''
    for (const [key, value] of snapshots) {
      if (value.expires <= Date.now()) snapshots.delete(key)
    }
    const incoming = snapshots.get(visit)
    if (historyMove) {
      const previousVisit = historyVisits.get(historyIndex)
      if (previousVisit !== undefined) retainedListPath = path
      visit = previousVisit ?? ++serial
    } else if (explicit && incoming?.source === path) {
      snapshots.delete(visit)
      visit = incoming.visit
      retainedListPath = path
      restore({ path, position: incoming.position, drawers: incoming.drawers })
    } else if (!ordinary && !explicit && !related && sameView(to, from)) {
      restore({ path, position: snapshot.position, drawers: [] })
    } else {
      visit = ++serial
      if (related && !ordinary) snapshots.set(visit, snapshot)
      if (snapshots.size > LIMIT) snapshots.delete(snapshots.keys().next().value!)
    }
    rememberVisit(historyIndex)
  }

  function restoreHistory(to: RouteLocationNormalized, saved: Coordinates) {
    if (to.query.commentId) return
    restore({ path: to.fullPath, position: saved, drawers: [] })
  }

  function clear() {
    snapshots.clear()
    historyVisits.clear()
    retainedListPath = ''
    explicitReturn = undefined
    visit = ++serial
    finish()
  }

  return {
    clear, capture, enter, incoming, restoreHistory, registerDrawer, markLoading, returnTo,
    isExplicitReturn: (from: string, to: string) => explicitReturn?.from === from && explicitReturn.to === to,
    isRestoring: (target: string) => retainedListPath === target,
    preserves: (target: string) => pending?.path === target,
  }
})

type Store = ReturnType<typeof usePageReturnStore>

export function installPageReturn(router: Router, store: Store) {
  let lastPosition = window.history.state?.position
  let click: { from: string; to: string; explicit: boolean; ordinary: boolean } | undefined
  const arrivals = new WeakMap<RouteLocationNormalized, Arrival>()

  router.beforeEach((to, from) => {
    const explicit = store.isExplicitReturn(from.fullPath, to.fullPath)
      || (click?.from === from.fullPath && click.to === to.fullPath && click.explicit)
    const ordinary = click?.from === from.fullPath && click.to === to.fullPath && click.ordinary
    const historyMove = window.history.state?.position !== lastPosition
    const linked = to.query.from !== undefined && to.query.from !== from.query.from
      && resolvePageSource(router, to.query.from) === from.fullPath
    arrivals.set(to, { snapshot: store.capture(from.fullPath), ordinary: !!ordinary, explicit: !!explicit,
      historyMove, related: linked || fixedSource(to, from) })
  })

  router.afterEach((to, from, failure) => {
    click = undefined
    if (failure) return
    lastPosition = window.history.state?.position
    const arrival = arrivals.get(to)
    if (arrival) store.enter(to, from, arrival)
  })

  return (event: MouseEvent) => {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return
    const anchor = event.target instanceof Element ? event.target.closest<HTMLAnchorElement>('a[href]') : null
    if (!anchor || anchor.target === '_blank') return
    const explicit = anchor.matches('.back-link, [data-page-return]')
    const ordinary = anchor.matches('.nav-link, .brand, .breadcrumbs a')
    const to = resolvePageSource(router, anchor.getAttribute('href'))
    if (to && (explicit || ordinary)) click = { from: router.currentRoute.value.fullPath, to, explicit, ordinary }
  }
}

export function resolvePageSource(router: Router, value: unknown) {
  if (typeof value !== 'string' || !value.startsWith('/') || value.startsWith('//') || /[\\\u0000-\u0020]/.test(value)) return ''
  const resolved = router.resolve(value)
  return resolved.matched.length && resolved.name !== 'not-found' && !resolved.meta.public ? resolved.fullPath : ''
}
