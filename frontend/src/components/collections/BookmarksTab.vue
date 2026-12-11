<script setup lang="ts">
import { t } from '@/i18n'
import AppIcon from '@/components/AppIcon.vue'
import type { PageBookmark } from '@/api/library'

defineProps<{
  bookmarks: PageBookmark[]
}>()

const emit = defineEmits<{
  openBookmark: [bookmark: PageBookmark]
  deleteBookmark: [bookmark: PageBookmark]
}>()
</script>

<template>
  <div>
    <div
      v-if="bookmarks.length > 0"
      class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] divide-y divide-[var(--card-border)]"
    >
      <div
        v-for="bm in bookmarks"
        :key="bm.id"
        tabindex="0"
        role="button"
        class="p-3.5 flex items-center justify-between gap-3 hover:bg-[var(--card-hover)] cursor-pointer"
        @click="emit('openBookmark', bm)"
        @keydown.enter.self="emit('openBookmark', bm)"
        @keydown.space.self.prevent="emit('openBookmark', bm)"
      >
        <div class="min-w-0">
          <div class="font-semibold truncate">
            {{ bm.seriesTitle }} — {{ bm.chapterTitle }}
          </div>
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5 tabular-nums">
            {{ t('bookmarks.pageLabel', { pageNumber: bm.pageNumber }) }}
            <span v-if="bm.label"> · {{ bm.label }}</span>
          </div>
        </div>
        <button
          type="button"
          class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center shrink-0"
          :title="t('bookmarks.deleteBookmark')"
          :aria-label="t('bookmarks.deleteBookmark')"
          @click.stop="emit('deleteBookmark', bm)"
        >
          <AppIcon name="trash" :size="14" />
        </button>
      </div>
    </div>
    <div
      v-else
      class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)]"
    >
      {{ t('bookmarks.noBookmarksSaved') }}
    </div>
  </div>
</template>
