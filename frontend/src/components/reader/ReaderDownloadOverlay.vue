<script setup lang="ts">
import { t } from '@/i18n'
import { computed } from 'vue'
import type { DownloadStatusResponse } from '@/types/models'
import { localizeServerMessage } from '@/utils/error'

const props = withDefaults(
  defineProps<{
    status: DownloadStatusResponse | null
    mode?: 'inline' | 'floating'
  }>(),
  {
    mode: 'inline',
  },
)

const isDownloadProgressActive = computed(() => {
  const s = props.status?.status
  return s === 'DOWNLOADING' || s === 'DECRYPTING' || s === 'READY' || s === 'FAILED'
})

const downloadStageLabel = computed(() => {
  switch (props.status?.status) {
    case 'DOWNLOADING':
      return t('download.downloadingFromGoogleDrive')
    case 'DECRYPTING':
      return t('download.decrypting')
    case 'READY':
      return t('download.preparingPages')
    case 'FAILED':
      return localizeServerMessage(props.status?.message, t('download.couldNotDownloadTheChapter'))
    default:
      return t('download.loadingPages')
  }
})

const downloadPercent = computed(() => {
  const s = props.status
  if (!s) return 0
  if (s.status === 'READY') return 100
  if (s.status === 'DECRYPTING') return Math.max(95, Math.min(99, Math.round(s.percent)))
  return Math.min(100, Math.max(0, Math.round(s.percent)))
})

const downloadSizeText = computed(() => {
  const s = props.status
  if (!s || s.totalBytes <= 0) return null
  const downloadedMb = (s.downloadedBytes / (1024 * 1024)).toFixed(1)
  const totalMb = (s.totalBytes / (1024 * 1024)).toFixed(1)
  return `${downloadedMb} / ${totalMb} MB`
})

const downloadSpeedText = computed(() => {
  const bps = props.status?.bytesPerSecond ?? 0
  if (bps <= 0 || props.status?.status !== 'DOWNLOADING') return null
  if (bps >= 1024 * 1024) {
    return `${(bps / (1024 * 1024)).toFixed(1)} MB/s`
  }
  return `${Math.round(bps / 1024)} KB/s`
})
</script>

<template>
  <div
    v-if="mode === 'floating' ? isDownloadProgressActive : true"
    :class="
      mode === 'floating'
        ? 'fixed inset-0 z-20 flex items-center justify-center pointer-events-none px-4'
        : 'w-full max-w-xs px-4'
    "
  >
    <div
      v-if="isDownloadProgressActive"
      class="w-full max-w-xs p-4 rounded-[var(--radius-lg)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] space-y-2.5 text-[var(--text-xs)]"
    >
      <div class="flex items-center justify-between gap-2">
        <span class="font-medium truncate">{{ downloadStageLabel }}</span>
        <span class="font-mono-code tabular-nums text-[var(--reader-text-muted)] shrink-0">
          {{ downloadPercent }}%
        </span>
      </div>
      <div class="w-full h-2 rounded-full bg-[var(--reader-control-bg)] overflow-hidden">
        <div
          class="h-full bg-sky-400 rounded-full transition-all duration-300 ease-out"
          :class="{ 'animate-pulse': status?.status === 'DECRYPTING' }"
          :style="{ width: `${downloadPercent}%` }"
        />
      </div>
      <div
        v-if="downloadSpeedText || downloadSizeText"
        class="flex items-center justify-between gap-2 font-mono-code tabular-nums text-[var(--text-2xs)] text-[var(--reader-text-muted)]"
      >
        <span>{{ downloadSpeedText ?? '' }}</span>
        <span>{{ downloadSizeText ?? '' }}</span>
      </div>
    </div>
    <div
      v-else
      class="text-center text-[var(--text-xs)] text-[var(--reader-text-muted)]"
    >
      {{ t('download.loadingPages') }}
    </div>
  </div>
</template>
