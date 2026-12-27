<script setup lang="ts">
import { t } from '@/i18n'
import { onBeforeUnmount, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { getChapterPageThumbnailUrl } from '@/api/library'

const props = defineProps<{
  chapterId: number
  contentVersion?: number
  currentPage: number
  totalPages: number
  bookmarked: Set<number>
}>()

const emit = defineEmits<{ select: [page: number] }>()

const track = ref<HTMLElement | null>(null)
const focusedPage = ref(props.currentPage)
const requested = ref(new Set<number>())
const failed = ref(new Set<number>())
const dragging = ref(false)
const DRAG_THRESHOLD = 5
let observer: IntersectionObserver | undefined
let pointerDrag: { id: number; startX: number; scrollLeft: number } | null = null
let suppressClick = false

function pageButton(page: number): HTMLButtonElement | null | undefined {
  return track.value?.querySelector<HTMLButtonElement>(`[data-thumbnail-page="${page}"]`)
}

function alignToCurrentPage(focus: boolean): void {
  const scroller = track.value
  const button = pageButton(props.currentPage)
  if (!scroller || !button) return

  focusedPage.value = props.currentPage
  scroller.scrollLeft += button.getBoundingClientRect().left - scroller.getBoundingClientRect().left
    - (scroller.clientWidth - button.offsetWidth) / 2
  if (focus) button.focus({ preventScroll: true })
}

function scrollThumbnails(event: WheelEvent): void {
  const scroller = track.value
  if (!scroller || event.ctrlKey) return
  event.preventDefault()
  const unit = event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? scroller.clientWidth : 1
  scroller.scrollLeft += unit * (Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : event.deltaY)
}

function startDrag(event: PointerEvent): void {
  const scroller = track.value
  if (!scroller || !event.isPrimary || event.button !== 0) return

  suppressClick = false
  pointerDrag = { id: event.pointerId, startX: event.clientX, scrollLeft: scroller.scrollLeft }
  // Capture on the original control so a tap still clicks that thumbnail.
  const target = event.target instanceof Element ? event.target.closest('button') : null
  const captureTarget = target ?? scroller
  captureTarget.setPointerCapture(event.pointerId)
}

function dragThumbnails(event: PointerEvent): void {
  const scroller = track.value
  if (!scroller || pointerDrag?.id !== event.pointerId) return

  const delta = event.clientX - pointerDrag.startX
  if (!dragging.value && Math.abs(delta) < DRAG_THRESHOLD) return

  dragging.value = true
  scroller.scrollLeft = pointerDrag.scrollLeft - delta
}

function finishDrag(event: PointerEvent): void {
  if (pointerDrag?.id !== event.pointerId) return
  suppressClick = dragging.value
  dragging.value = false
  pointerDrag = null
}

function preventDragClick(event: MouseEvent): void {
  if (!suppressClick || event.detail === 0) return
  suppressClick = false
  event.preventDefault()
  event.stopPropagation()
}

function moveThumbnailFocus(direction: -1 | 1): void {
  const page = Math.min(props.totalPages, Math.max(1, focusedPage.value + direction))
  pageButton(page)?.focus()
}

watch(track, (scroller) => {
  if (!scroller) return
  alignToCurrentPage(true)

  // Start observing after centering so opening at a late page doesn't request the opening pages.
  observer = new IntersectionObserver((entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue
      const button = entry.target as HTMLButtonElement
      requested.value.add(Number(button.dataset.thumbnailPage))
      observer?.unobserve(button)
    }
  }, { root: scroller, rootMargin: '0px 72px' })
  scroller.querySelectorAll('[data-thumbnail-page]').forEach((button) => observer?.observe(button))
}, { flush: 'post' })

watch(() => props.currentPage, () => alignToCurrentPage(false), { flush: 'post' })

onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <section
    id="reader-thumbnail-strip"
    :aria-label="t('thumbnails.pageThumbnails')"
    class="border-b border-[var(--reader-chrome-border)] bg-[var(--reader-popup-bg)] px-2 pt-4 pb-2 sm:px-4"
  >
    <div
      ref="track"
      class="overflow-hidden overscroll-x-contain touch-pan-y"
      :class="dragging ? 'cursor-grabbing' : 'cursor-grab'"
      @wheel.stop="scrollThumbnails"
      @pointerdown="startDrag"
      @pointermove="dragThumbnails"
      @pointerup="finishDrag"
      @pointercancel="finishDrag"
      @lostpointercapture="finishDrag"
      @dragstart.prevent
      @click.capture="preventDragClick"
    >
      <div class="mx-auto flex w-max gap-1.5 px-1 py-1">
        <button
          v-for="page in totalPages"
          :key="page"
          type="button"
          :data-thumbnail-page="page"
          :aria-label="t('thumbnails.pageLabel', { page }) + (bookmarked.has(page) ? ' · ' + t('chapterDrawer.bookmarks') : '')"
          :aria-current="page === currentPage ? 'page' : undefined"
          :tabindex="page === focusedPage ? 0 : -1"
          class="flex w-[72px] shrink-0 cursor-inherit flex-col items-center gap-1 rounded-[var(--radius-sm)] border px-1 py-1 font-mono-code tabular-nums sm:w-[84px]"
          :class="page === currentPage
            ? 'border-[var(--primary)] bg-[var(--reader-control-hover)] font-semibold'
            : 'border-transparent text-[var(--reader-text-muted)] hover:bg-[var(--reader-control-bg)] hover:text-[var(--reader-text)]'"
          @focus="focusedPage = page"
          @keydown.left.prevent="moveThumbnailFocus(-1)"
          @keydown.right.prevent="moveThumbnailFocus(1)"
          @click="emit('select', page)"
        >
          <span class="relative flex h-20 w-full items-center justify-center overflow-hidden rounded-sm bg-[var(--reader-control-bg)] sm:h-28">
            <img
              v-if="requested.has(page) && !failed.has(page)"
              :src="getChapterPageThumbnailUrl(chapterId, page, contentVersion)"
              alt=""
              decoding="async"
              draggable="false"
              class="absolute inset-0 h-full w-full object-contain"
              @error="failed.add(page)"
            />
            <AppIcon v-else name="image" :size="16" />
            <span v-if="bookmarked.has(page)" :title="t('chapterDrawer.bookmarks')"
              class="absolute top-1 right-1 size-2.5 rounded-full bg-[var(--primary)] ring-2 ring-white" />
          </span>
          <span>{{ page }}</span>
        </button>
      </div>
    </div>
  </section>
</template>
