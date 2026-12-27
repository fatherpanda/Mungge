<script setup lang="ts">
import { t } from '@/i18n'
import { ref, watch } from 'vue'
import { getBookmarks, type PageBookmark } from '@/api/library'
import type { Chapter } from '@/types/models'
import AppIcon from '@/components/AppIcon.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'

const props = withDefaults(
  defineProps<{
    open: boolean
    chapters: Chapter[]
    currentChapterId: number | null
    /** 챕터별 첫 페이지 표지 단독 설정 맵 (true: 1p 단독, false: 1-2p) */
    chapterFirstPageMap?: Record<number, boolean>
  }>(),
  {
    chapterFirstPageMap: () => ({}),
  },
)

const emit = defineEmits<{
  close: []
  select: [chapter: Chapter]
  bookmark: [bookmark: PageBookmark]
}>()

const showBookmarks = ref(false)
const bookmarks = ref<PageBookmark[]>([])
const loading = ref(false)
const failed = ref(false)

watch(() => props.open, () => { showBookmarks.value = false })
watch(showBookmarks, async (active, _, onCleanup) => {
  if (!active) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  failed.value = false
  try {
    const order = new Map(props.chapters.map((chapter, index) => [chapter.id, index]))
    const items = await getBookmarks(undefined, { signal: controller.signal })
    bookmarks.value = items.filter(item => order.has(item.chapterId))
      .sort((a, b) => order.get(a.chapterId)! - order.get(b.chapterId)! || a.pageNumber - b.pageNumber)
  } catch {
    if (!controller.signal.aborted) failed.value = true
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
})

const drawerRef = ref<HTMLElement | null>(null)

useModalFocusTrap({
  containerRef: drawerRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

function getProgressPercent(chapter: Chapter): number {
  const total = chapter.totalPages || 0
  if (total <= 0) return 0
  const current = chapter.progress?.currentPage ?? 0
  return Math.min(100, Math.round((current / total) * 100))
}

function getFirstPageLabel(chapterId: number): string {
  const value = props.chapterFirstPageMap[chapterId]
  if (value === undefined) return ''
  return value ? t('chapterDrawer.firstPageAlone') : '1-2p'
}
</script>

<template>
  <div
    v-if="open"
    class="fixed inset-0 z-[var(--z-reader-drawer)] bg-[var(--overlay-backdrop)] sm:hidden"
    aria-hidden="true"
    @click="emit('close')"
  />
  <aside
    v-if="open"
    ref="drawerRef"
    role="dialog"
    aria-modal="true"
    :aria-label="t('chapterDrawer.chapterList')"
    class="fixed sm:absolute right-0 top-0 bottom-0 z-[var(--z-reader-drawer)] w-[var(--reader-drawer-width)] max-w-[85vw] bg-[var(--reader-drawer-bg)] text-[var(--reader-text)] border-l border-[var(--reader-popup-border)] shadow-[var(--shadow-modal)] flex flex-col text-[var(--text-xs)] pt-[env(safe-area-inset-top)] pb-[env(safe-area-inset-bottom)] pr-[env(safe-area-inset-right)]"
  >
    <!-- Header -->
    <div
      class="flex items-center justify-between px-3.5 py-3 border-b border-[var(--reader-chrome-border)] shrink-0"
    >
      <div class="flex items-center gap-2">
        <span class="font-semibold text-[var(--text-sm)]">{{ t('chapterDrawer.chapterList') }}</span>
        <span class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] tabular-nums">
          {{ t('chapterDrawer.volumeCount', { length: chapters.length }, chapters.length) }}
        </span>
      </div>
      <button
        type="button"
        class="w-7 h-7 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center"
        :title="t('common.close')"
        :aria-label="t('common.close')"
        @click="emit('close')"
      >
        <AppIcon name="close" :size="15" />
      </button>
    </div>

    <div class="grid grid-cols-2 border-b border-[var(--reader-chrome-border)]">
      <button v-for="tab in [false, true]" :key="String(tab)" type="button" :aria-pressed="showBookmarks === tab"
        class="py-3 border-b-2" :class="showBookmarks === tab ? 'border-[var(--primary)] font-semibold' : 'border-transparent text-[var(--reader-text-muted)]'"
        @click="showBookmarks = tab">
        {{ t(tab ? 'chapterDrawer.bookmarks' : 'chapterDrawer.chapters') }}
      </button>
    </div>
    <div v-if="showBookmarks" class="flex-1 overflow-y-auto p-2.5 space-y-1.5">
      <p v-if="loading" role="status">{{ t('common.loading') }}</p>
      <p v-else-if="failed" role="alert">{{ t('chapterDrawer.failed') }}</p>
      <p v-else-if="!bookmarks.length" class="py-8 text-center text-[var(--reader-text-muted)]">
        {{ t('bookmarks.noBookmarksSaved') }}
      </p>
      <template v-else>
        <button v-for="item in bookmarks" :key="item.id" type="button"
          class="flex w-full items-center gap-2 p-3 text-left rounded-[var(--radius-md)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)]"
          @click="emit('bookmark', item)">
          <AppIcon name="bookmark-filled" :size="15" />
          <span class="flex-1 min-w-0">
            <span class="block truncate">{{ item.chapterTitle }}</span>
            <span v-if="item.label" class="block truncate text-[var(--reader-text-muted)]">{{ item.label }}</span>
          </span>
          <span class="tabular-nums">{{ t('bookmarks.pageLabel', { pageNumber: item.pageNumber }) }}</span>
        </button>
      </template>
    </div>
    <div v-else class="flex-1 overflow-y-auto p-2.5 space-y-1.5">
      <button
        v-for="chapter in chapters"
        :key="chapter.id"
        type="button"
        class="w-full text-left p-2.5 rounded-[var(--radius-md)] border transition-colors space-y-1.5"
        :class="
          chapter.id === currentChapterId
            ? 'bg-[var(--primary-subtle)] border-[var(--primary-border)]'
            : 'bg-[var(--reader-control-bg)] border-transparent hover:bg-[var(--reader-control-hover)]'
        "
        @click="emit('select', chapter)"
      >
        <div class="flex items-start justify-between gap-2">
          <span class="font-medium line-clamp-1">{{ chapter.title }}</span>
          <span
            class="shrink-0 px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] font-medium"
            :style="
              chapter.isCached || chapter.storageType === 'LOCAL'
                ? {
                    backgroundColor: 'var(--badge-cache-bg)',
                    color: 'var(--badge-cache-fg)',
                  }
                : {
                    backgroundColor: 'var(--badge-gdrive-bg)',
                    color: 'var(--badge-gdrive-fg)',
                  }
            "
          >
            {{ chapter.isCached ? t('chapterDrawer.cached') : chapter.storageType === 'GDRIVE_ENC' ? 'GDrive' : t('chapterDrawer.local') }}
          </span>
        </div>

        <div class="flex items-center justify-between gap-2 text-[var(--text-2xs)] text-[var(--reader-text-muted)]">
          <span class="tabular-nums">
            {{ chapter.progress?.currentPage ?? 0 }} / {{ chapter.totalPages }}p ({{ getProgressPercent(chapter) }}%)
          </span>
          <span
            v-if="chapterFirstPageMap[chapter.id] !== undefined"
            class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border"
            style="
              background-color: var(--scope-chapter-bg);
              color: var(--scope-chapter-fg);
              border-color: var(--scope-chapter-border);
            "
          >
            {{ getFirstPageLabel(chapter.id) }}
          </span>
        </div>

        <!-- Mini Progress Bar -->
        <div class="h-1 w-full rounded-[var(--radius-full)] bg-black/40 overflow-hidden">
          <div
            class="h-full bg-[var(--primary)] transition-[width] duration-200"
            :style="{ width: `${getProgressPercent(chapter)}%` }"
          />
        </div>
      </button>

      <div
        v-if="chapters.length === 0"
        class="py-8 text-center text-[var(--reader-text-muted)]"
      >
        {{ t('chapterDrawer.empty') }}
      </div>
    </div>
  </aside>
</template>
