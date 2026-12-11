<script setup lang="ts">
import { t } from '@/i18n'
import { nextTick, onMounted, onUnmounted, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    title: string
    count?: number
    viewAllTo?: string
    viewAllLabel?: string
    itemCount?: number
  }>(),
  {
    count: undefined,
    viewAllTo: undefined,
    viewAllLabel: t('shelf.viewAll'),
    itemCount: 0,
  },
)

const trackRef = ref<HTMLElement | null>(null)
const canScrollLeft = ref(false)
const canScrollRight = ref(false)
let resizeObserver: ResizeObserver | null = null

function updateScrollButtons(): void {
  const el = trackRef.value
  if (!el) {
    canScrollLeft.value = false
    canScrollRight.value = false
    return
  }
  canScrollLeft.value = el.scrollLeft > 4
  canScrollRight.value = el.scrollLeft + el.clientWidth < el.scrollWidth - 4
}

function scrollTrack(direction: -1 | 1): void {
  const el = trackRef.value
  if (!el) return
  const distance = Math.max(240, Math.round(el.clientWidth * 0.8))
  el.scrollBy({ left: direction * distance })
}

watch(
  () => props.itemCount,
  async () => {
    await nextTick()
    updateScrollButtons()
  },
)

onMounted(() => {
  updateScrollButtons()
  if (typeof ResizeObserver !== 'undefined' && trackRef.value) {
    resizeObserver = new ResizeObserver(() => {
      updateScrollButtons()
    })
    resizeObserver.observe(trackRef.value)
  }
})

onUnmounted(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
})
</script>

<template>
  <section
    class="space-y-3"
    role="region"
    aria-roledescription="carousel"
    :aria-label="title"
  >
    <div class="flex items-center justify-between gap-3">
      <div class="flex items-center gap-2 min-w-0">
        <h2 class="text-[var(--text-sm)] font-semibold truncate">{{ title }}</h2>
        <span
          v-if="count !== undefined"
          class="px-1.5 py-0.5 rounded-[var(--radius-sm)] bg-[var(--bg-subtle)] border border-[var(--border)] text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums"
        >
          {{ count }}
        </span>
      </div>

      <div class="flex items-center gap-1.5 shrink-0">
        <div class="hidden sm:flex items-center gap-1">
          <button
            type="button"
            class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--foreground)] inline-flex items-center justify-center transition-opacity disabled:opacity-35 disabled:cursor-not-allowed touch-manipulation"
            :disabled="!canScrollLeft"
            :aria-label="t('shelf.scrollBack', { title })"
            @click="scrollTrack(-1)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4">
              <path
                fill-rule="evenodd"
                d="M12.79 5.23a.75.75 0 01-.02 1.06L8.832 10l3.938 3.71a.75.75 0 11-1.04 1.08l-4.5-4.25a.75.75 0 010-1.08l4.5-4.25a.75.75 0 011.06.02z"
                clip-rule="evenodd"
              />
            </svg>
          </button>
          <button
            type="button"
            class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--foreground)] inline-flex items-center justify-center transition-opacity disabled:opacity-35 disabled:cursor-not-allowed touch-manipulation"
            :disabled="!canScrollRight"
            :aria-label="t('shelf.scrollForward', { title })"
            @click="scrollTrack(1)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4">
              <path
                fill-rule="evenodd"
                d="M7.21 14.77a.75.75 0 01.02-1.06L11.168 10 7.23 6.29a.75.75 0 111.04-1.08l4.5 4.25a.75.75 0 010 1.08l-4.5 4.25a.75.75 0 01-1.06-.02z"
                clip-rule="evenodd"
              />
            </svg>
          </button>
        </div>

        <RouterLink
          v-if="viewAllTo"
          :to="viewAllTo"
          class="ml-1 text-[var(--text-xs)] text-[var(--link)] hover:text-[var(--link-hover)] whitespace-nowrap"
        >
          {{ viewAllLabel }}
        </RouterLink>
      </div>
    </div>

    <div
      ref="trackRef"
      tabindex="0"
      role="group"
      :aria-label="t('shelf.list', { title })"
      class="shelf-track flex gap-3.5 overflow-x-auto no-scrollbar pb-1 snap-x snap-proximity touch-manipulation focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--focus-ring)] rounded-[var(--radius-md)]"
      @scroll.passive="updateScrollButtons"
    >
      <slot />
    </div>
  </section>
</template>

<style scoped>
.shelf-track {
  overscroll-behavior-x: contain;
}

@media (prefers-reduced-motion: no-preference) {
  .shelf-track {
    scroll-behavior: smooth;
  }
}
</style>
