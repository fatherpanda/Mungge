<script setup lang="ts">
import { t } from '@/i18n'
import { ref } from 'vue'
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
}>()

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
  if (value === undefined) return t('chapterDrawer.firstPageAlone')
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

    <!-- Chapter List -->
    <div class="flex-1 overflow-y-auto p-2.5 space-y-1.5">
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
              chapter.isCached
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
            {{ chapter.isCached ? t('chapterDrawer.cached') : 'GDrive' }}
          </span>
        </div>

        <div class="flex items-center justify-between gap-2 text-[var(--text-2xs)] text-[var(--reader-text-muted)]">
          <span class="tabular-nums">
            {{ chapter.progress?.currentPage ?? 0 }} / {{ chapter.totalPages }}p ({{ getProgressPercent(chapter) }}%)
          </span>
          <span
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
