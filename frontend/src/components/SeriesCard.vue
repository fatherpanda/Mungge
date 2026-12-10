<script setup lang="ts">
import { computed } from 'vue'
import type { Series, StorageType } from '@/types/models'

const props = withDefaults(
  defineProps<{
    series: Series
    coverUrl?: string | null
    subtitle?: string
    progressPercent?: number
    progressText?: string
    isCached?: boolean
    storageType?: StorageType
    settingSummary?: string
    actionLabel?: string
    selectable?: boolean
    selected?: boolean
    isLooseVolume?: boolean
    variant?: 'default' | 'compact'
  }>(),
  {
    coverUrl: null,
    subtitle: '',
    progressPercent: 0,
    progressText: '',
    isCached: false,
    storageType: 'GDRIVE_ENC',
    settingSummary: '',
    actionLabel: '이어보기 →',
    selectable: false,
    selected: false,
    isLooseVolume: false,
    variant: 'default',
  },
)

const emit = defineEmits<{
  open: [series: Series]
  'open-detail': [series: Series]
  'toggle-select': [seriesId: number]
}>()

const clampedProgress = computed(() => Math.min(100, Math.max(0, Math.round(props.progressPercent))))

const cloudSyncStatus = computed<'all' | 'partial' | 'none'>(() => {
  const total = props.series.totalChapters ?? 0
  const synced = props.series.cloudSyncedChapters ?? 0
  if (total > 0) {
    if (synced >= total) return 'all'
    if (synced > 0) return 'partial'
    return 'none'
  }
  return props.storageType === 'GDRIVE_ENC' ? 'all' : 'none'
})

const cloudSyncColor = computed(() => {
  if (cloudSyncStatus.value === 'all') return '#22c55e'
  if (cloudSyncStatus.value === 'partial') return '#eab308'
  return '#ef4444'
})

const cloudSyncTitle = computed(() => {
  if (cloudSyncStatus.value === 'all') return 'Google Drive 전체 동기화됨'
  if (cloudSyncStatus.value === 'partial') {
    return `일부 동기화됨 (${props.series.cloudSyncedChapters ?? 0}/${props.series.totalChapters ?? 0})`
  }
  return 'Google Drive 미동기화 (로컬 전용)'
})

function handleCoverClick(): void {
  if (props.selectable) {
    emit('toggle-select', props.series.id)
    return
  }
  emit('open', props.series)
}

function handleTitleClick(): void {
  if (props.selectable) {
    emit('toggle-select', props.series.id)
    return
  }
  emit('open-detail', props.series)
}
</script>

<template>
  <article
    class="group relative flex flex-col overflow-hidden rounded-[var(--radius-lg)] transition-colors"
    :class="
      selectable && selected
        ? 'border-2 border-[var(--primary)] bg-[var(--primary-subtle)]'
        : 'border border-[var(--border)] bg-[var(--card)] hover:border-[var(--primary)]'
    "
  >
    <!-- Cover Area (2:3 Fixed Ratio) -->
    <div
      class="relative cover-ratio w-full overflow-hidden bg-[var(--bg-subtle)] cursor-pointer"
      @click="handleCoverClick"
    >
      <img
        v-if="coverUrl"
        :src="coverUrl"
        :alt="series.title"
        loading="lazy"
        class="w-full h-full object-cover transition-transform duration-200 group-hover:scale-[1.02]"
      />
      <div
        v-else
        class="w-full h-full flex flex-col items-center justify-center p-3 text-center select-none bg-[var(--bg-subtle)]"
      >
        <span class="text-[var(--text-xs)] font-semibold text-[var(--foreground)] line-clamp-3">
          {{ series.title }}
        </span>
        <span
          v-if="series.author"
          class="mt-1 text-[var(--text-2xs)] text-[var(--muted-foreground)] line-clamp-1"
        >
          {{ series.author }}
        </span>
      </div>

      <!-- MANUAL_FLAT Selection Checkbox (Top-Left, 20x20px) -->
      <button
        v-if="selectable"
        type="button"
        role="checkbox"
        :aria-checked="selected"
        :aria-label="`${series.title} 선택`"
        class="absolute top-2 left-2 w-5 h-5 rounded-[var(--radius-sm)] border flex items-center justify-center text-[11px] font-bold transition-colors"
        :class="
          selected
            ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-black/65 border-white/50 text-transparent hover:border-white'
        "
        @click.stop="emit('toggle-select', series.id)"
      >
        ✓
      </button>

      <!-- Top-Right Badges (Loose Volume + Storage Status) -->
      <div class="absolute top-2 right-2 flex items-center gap-1">
        <span
          v-if="isLooseVolume"
          class="px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] font-medium bg-[var(--bg-subtle)] text-[var(--muted-foreground)] border border-[var(--border)]"
        >
          낱권
        </span>
        <span
          class="w-6 h-6 rounded-[var(--radius-sm)] flex items-center justify-center bg-black/65 backdrop-blur-xs border border-white/15"
          :title="cloudSyncTitle"
          :aria-label="cloudSyncTitle"
        >
          <svg
            xmlns="http://www.w3.org/2000/svg"
            viewBox="0 0 24 24"
            fill="currentColor"
            class="w-4 h-4"
            :style="{ color: cloudSyncColor }"
          >
            <path d="M19.35 10.04A7.49 7.49 0 0 0 12 4C9.11 4 6.6 5.64 5.35 8.04A5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z" />
          </svg>
        </span>
      </div>

      <!-- Hover Quick-Open Overlay (disabled in selectable mode) -->
      <div
        v-if="!selectable"
        class="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/30 opacity-0 transition-opacity duration-150 group-hover:opacity-100"
        aria-hidden="true"
      >
        <span
          class="w-10 h-10 rounded-full bg-black/75 border border-white/25 text-white flex items-center justify-center shadow-sm"
        >
          <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="currentColor" class="w-5 h-5 ml-0.5">
            <path d="M8 5.14v14l11-7-11-7z" />
          </svg>
        </span>
      </div>

      <!-- Bottom Progress Bar (6px for default, 4px for compact) -->
      <div
        class="absolute inset-x-0 bottom-0 bg-black/50"
        :class="variant === 'compact' ? 'h-1' : 'h-1.5'"
      >
        <div
          class="h-full bg-[var(--primary)] transition-[width] duration-200"
          :style="{ width: `${clampedProgress}%` }"
        />
      </div>
    </div>

    <!-- Meta Area (Title Only) -->
    <div :class="variant === 'compact' ? 'p-2.5' : 'p-3'">
      <button
        type="button"
        class="block w-full truncate text-center text-[var(--text-xs)] font-semibold text-[var(--foreground)] hover:text-[var(--link)]"
        :title="series.title"
        @click="handleTitleClick"
      >
        {{ series.title }}
      </button>
    </div>
  </article>
</template>
