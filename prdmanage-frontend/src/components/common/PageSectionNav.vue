<script setup lang="ts">
import { useTemplateRef } from 'vue'
import { notifyPageScrollIntent } from '../../composables/usePageReturn'

interface PageSection {
  headingId: string
  label: string
  available?: boolean
}

const props = defineProps<{ label: string; topId: string; sections: readonly PageSection[] }>()
const navigation = useTemplateRef<HTMLElement>('navigation')

function jump(section?: PageSection) {
  const target = document.getElementById(section?.headingId ?? props.topId)
  if (!target || section?.available === false) return

  const obstruction = navigation.value?.getBoundingClientRect().height ?? 0
  const top = section ? window.scrollY + target.getBoundingClientRect().top - obstruction - 12 : 0
  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  notifyPageScrollIntent()
  target.focus({ preventScroll: true })
  window.scrollTo({ top: Math.max(0, top), behavior: reduceMotion ? 'instant' : 'smooth' })
}
</script>

<template>
  <nav ref="navigation" class="actions surface page-section-nav" :aria-label="label">
    <button class="button" type="button" :aria-controls="topId" @click="jump()">概览</button>
    <button v-for="section in sections" :key="section.headingId" class="button" type="button"
      :aria-controls="section.available === false ? undefined : section.headingId"
      :disabled="section.available === false" @click="jump(section)">{{ section.label }}</button>
  </nav>
</template>

<style scoped>
.page-section-nav { position: sticky; top: 0; z-index: 2; gap: 6px; padding: 8px; margin-bottom: 16px; }
.page-section-nav .button { max-width: 100%; white-space: normal; text-align: start; }
</style>
