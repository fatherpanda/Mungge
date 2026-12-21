<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onMounted, ref } from 'vue'
import { useRoute, RouterLink } from 'vue-router'
import {
  evictCache,
  getCacheStatus,
  getDuplicates,
  getGDriveStatus,
  getIngestJobs,
  retryIngestJob,
} from '@/api/admin'
import SettingsGDriveCard from '@/components/settings/SettingsGDriveCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import { useSseEvents } from '@/composables/useSseEvents'
import { extractApiErrorMessage } from '@/utils/error'
import type {
  CacheStatusResponse,
  DuplicateFileGroup,
  GDriveStatusResponse,
  IngestJob,
} from '@/types/models'

const route = useRoute()

const gdrive = ref<GDriveStatusResponse | null>(null)
const cache = ref<CacheStatusResponse | null>(null)
const jobs = ref<IngestJob[]>([])
const loading = ref(false)
const evicting = ref(false)
const showEvictAllConfirm = ref(false)
const notice = ref<string | null>(null)
const retryingJobId = ref<number | null>(null)
const checkingDuplicates = ref(false)
const duplicatesChecked = ref(false)
const duplicateGroups = ref<DuplicateFileGroup[]>([])
const duplicateError = ref<string | null>(null)

const cacheUsagePercent = computed(() => {
  if (!cache.value || cache.value.maxBytes <= 0) return 0
  return Math.min(100, Math.round((cache.value.usedBytes / cache.value.maxBytes) * 100))
})

const isCacheHighWatermark = computed(
  () => cacheUsagePercent.value >= (cache.value?.highWatermarkPercent ?? 90),
)

function formatGb(bytes: number | undefined): string {
  if (!bytes || bytes <= 0) return '0.0 GB'
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`
}

async function loadAll(preserveNotice = false): Promise<void> {
  loading.value = true
  if (!preserveNotice) {
    notice.value = null
  }
  try {
    const [gd, ca, jb] = await Promise.all([
      getGDriveStatus().catch(() => null),
      getCacheStatus().catch(() => null),
      getIngestJobs().catch(() => []),
    ])
    gdrive.value = gd
    cache.value = ca
    jobs.value = jb
  } finally {
    loading.value = false
  }
}

async function handleEvictCache(mode: 'normal' | 'all'): Promise<void> {
  evicting.value = true
  notice.value = null
  try {
    await evictCache(mode)
    notice.value = mode === 'all' ? t('cloud.clearedTheLocalCache') : t('cloud.clearedTheExpiredCacheEntries')
    await loadAll(true)
  } catch {
    notice.value = t('cloud.couldNotCleanUpTheCache')
  } finally {
    evicting.value = false
  }
}

async function confirmEvictAllCache(): Promise<void> {
  await handleEvictCache('all')
  showEvictAllConfirm.value = false
}

async function handleRetryJob(job: IngestJob): Promise<void> {
  if (retryingJobId.value !== null) return
  retryingJobId.value = job.id
  notice.value = null
  try {
    await retryIngestJob(job.id)
    notice.value = t('cloud.retryTriggered', { filename: job.sourceFilename })
    await loadAll(true)
  } catch (err) {
    notice.value = extractApiErrorMessage(err, t('cloud.couldNotRetryJob'))
  } finally {
    retryingJobId.value = null
  }
}

async function handleCheckDuplicates(): Promise<void> {
  if (checkingDuplicates.value) return
  checkingDuplicates.value = true
  duplicateError.value = null
  try {
    const res = await getDuplicates()
    duplicateGroups.value = res.groups ?? []
    duplicatesChecked.value = true
  } catch (err) {
    duplicateError.value = extractApiErrorMessage(err, t('cloud.couldNotCheckDuplicates'))
  } finally {
    checkingDuplicates.value = false
  }
}

const { connected: sseConnected, reconnecting: sseReconnecting, stopped: sseStopped } = useSseEvents({
  handlers: {
    'ingest.scan.completed': () => {
      void loadAll(true)
    },
    'backup.completed': () => {
      void loadAll(true)
    },
  },
})

onMounted(() => {
  if (route.query.gdrive === 'connected') {
    notice.value = t('cloud.connectedToGoogleDriveThroughOauth2')
  } else if (route.query.gdrive === 'error') {
    notice.value = t('cloud.couldNotConnectToGoogleDriveThroughOauth2')
  }
  void loadAll(Boolean(notice.value))
})
</script>

<template>
  <div class="space-y-5 text-[var(--text-xs)]">
    <div
      v-if="notice"
      class="p-2.5 rounded-[var(--radius-md)] border"
      style="
        background-color: var(--info-subtle);
        border-color: var(--info-border);
        color: var(--info-foreground);
      "
    >
      {{ notice }}
    </div>

    <!-- 2-Column Storage Summary Cards -->
    <div class="grid grid-cols-1 lg:grid-cols-12 gap-4 items-start">
      <div class="lg:col-span-7">
        <SettingsGDriveCard :gdrive="gdrive" @updated="loadAll(true)" />
      </div>

      <!-- Local Hot SSD Cache -->
      <div class="lg:col-span-5 p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
        <div class="flex items-center justify-between gap-2">
          <div>
            <h2 class="text-[var(--text-sm)] font-semibold">{{ t('cloud.localDecryptedCacheHotSsd') }}</h2>
            <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
              {{ t('cloud.cachePolicy', { ttlDays: cache?.ttlDays ?? 7, highWatermarkPercent: cache?.highWatermarkPercent ?? 90 }) }}
            </p>
          </div>
          <div class="flex items-center gap-2">
            <button
              type="button"
              :disabled="evicting"
              class="text-[var(--link)] hover:text-[var(--link-hover)] disabled:opacity-50"
              @click="handleEvictCache('normal')"
            >
              {{ t('backup.cleanUpNow') }}
            </button>
            <button
              type="button"
              :disabled="evicting"
              class="text-[var(--danger-foreground)] hover:underline disabled:opacity-50"
              @click="showEvictAllConfirm = true"
            >
              {{ t('cloud.clearAll') }}
            </button>
          </div>
        </div>

        <div class="flex items-baseline justify-between">
          <span class="text-[var(--text-lg)] font-bold tabular-nums">
            {{ formatGb(cache?.usedBytes) }}
          </span>
          <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
            {{ t('cloud.cacheUsage', { maxSize: formatGb(cache?.maxBytes), cacheUsagePercent, chapterCount: cache?.cachedChapterCount ?? 0 }, cache?.cachedChapterCount ?? 0) }}
          </span>
        </div>

        <div class="h-1.5 w-full rounded-[var(--radius-full)] bg-[var(--bg-subtle)] overflow-hidden">
          <div
            class="h-full transition-[width] duration-200"
            :style="{
              width: `${cacheUsagePercent}%`,
              backgroundColor: isCacheHighWatermark ? 'var(--warning)' : 'var(--success)',
            }"
          />
        </div>
      </div>
    </div>

    <!-- Watch Folder 2-Phase Ingest Queue -->
    <div class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] overflow-hidden">
      <div class="px-4 py-3 border-b border-[var(--border)] flex items-center justify-between gap-2">
        <div class="flex items-center gap-2 min-w-0">
          <h3 class="text-[var(--text-sm)] font-semibold">{{ t('cloud.twoPhaseWatchFolderImportQueue') }}</h3>
          <span
            v-if="sseConnected"
            class="text-[var(--text-2xs)] px-1.5 py-0.5 rounded-[var(--radius-sm)] border"
            style="
              background-color: var(--success-subtle);
              border-color: var(--success-border);
              color: var(--success-foreground);
            "
          >
            {{ t('cloud.liveConnected') }}
          </span>
          <span
            v-else-if="sseReconnecting"
            class="text-[var(--text-2xs)] px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)]"
          >
            {{ t('cloud.liveReconnecting') }}
          </span>
          <span
            v-else-if="sseStopped"
            class="text-[var(--text-2xs)] px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)]"
          >
            {{ t('cloud.liveDisconnected') }}
          </span>
        </div>
        <button
          type="button"
          class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
          :title="t('common.refresh')"
          :aria-label="t('common.refresh')"
          @click="loadAll()"
        >
          <AppIcon name="refresh" :size="14" />
        </button>
      </div>

      <div class="overflow-x-auto">
        <table class="w-full text-left border-collapse">
          <thead>
            <tr class="border-b border-[var(--border)] text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              <th class="px-4 py-2 font-semibold">{{ t('cloud.originalFilename') }}</th>
              <th class="px-4 py-2 font-semibold">{{ t('cloud.encryptedFilename') }}</th>
              <th class="px-4 py-2 font-semibold">{{ t('cloud.stage') }}</th>
              <th class="px-4 py-2 font-semibold text-right">{{ t('common.progress') }}</th>
              <th class="px-4 py-2 font-semibold text-right">{{ t('cloud.actions') }}</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-[var(--card-border)]">
            <tr v-for="job in jobs" :key="job.id" class="hover:bg-[var(--card-hover)]">
              <td class="px-4 py-2.5 font-medium truncate max-w-[240px]">{{ job.sourceFilename }}</td>
              <td class="px-4 py-2.5 font-mono-code text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                {{ job.encryptedName || '-' }}
              </td>
              <td class="px-4 py-2.5">
                <span
                  class="px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border"
                  :style="
                    job.status === 'DONE'
                      ? {
                          backgroundColor: 'var(--success-subtle)',
                          color: 'var(--success-foreground)',
                          borderColor: 'var(--success-border)',
                        }
                      : job.status === 'FAILED'
                        ? {
                            backgroundColor: 'var(--danger-subtle)',
                            color: 'var(--danger-foreground)',
                            borderColor: 'var(--danger-border)',
                          }
                        : {
                            backgroundColor: 'var(--info-subtle)',
                            color: 'var(--info-foreground)',
                            borderColor: 'var(--info-border)',
                          }
                  "
                >
                  {{ t(`cloud.ingestStatus.${job.status}`) }}
                </span>
              </td>
              <td class="px-4 py-2.5 text-right font-mono-code tabular-nums">
                {{ job.progressPercent ?? (job.status === 'DONE' ? 100 : 0) }}%
              </td>
              <td class="px-4 py-2.5 text-right">
                <button
                  v-if="job.status === 'FAILED'"
                  type="button"
                  :disabled="retryingJobId !== null"
                  class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-2xs)] font-medium disabled:opacity-50"
                  @click="handleRetryJob(job)"
                >
                  {{ retryingJobId === job.id ? t('cloud.retrying') : t('cloud.retry') }}
                </button>
                <span v-else class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">-</span>
              </td>
            </tr>
            <tr v-if="!loading && jobs.length === 0">
              <td colspan="5" class="px-4 py-8 text-center text-[var(--muted-foreground)]">
                {{ t('cloud.noActiveOrRecentlyCompletedImportJobs') }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- Duplicate Files Check Section -->
    <div class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] overflow-hidden">
      <div class="px-4 py-3 border-b border-[var(--border)] flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 class="text-[var(--text-sm)] font-semibold">{{ t('cloud.duplicateFiles') }}</h3>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
            {{ t('cloud.duplicateFilesHint') }}
          </p>
        </div>
        <button
          type="button"
          :disabled="checkingDuplicates"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] text-[var(--text-xs)] font-medium disabled:opacity-50"
          @click="handleCheckDuplicates"
        >
          {{ checkingDuplicates ? t('cloud.checkingDuplicates') : t('cloud.checkDuplicates') }}
        </button>
      </div>

      <div v-if="duplicateError" class="px-4 py-3 text-[var(--danger-foreground)] bg-[var(--danger-subtle)]">
        {{ duplicateError }}
      </div>

      <div v-else-if="!duplicatesChecked" class="px-4 py-6 text-center text-[var(--muted-foreground)]">
        {{ t('cloud.duplicateCheckNotRun') }}
      </div>

      <div v-else-if="duplicateGroups.length === 0" class="px-4 py-6 text-center text-[var(--muted-foreground)]">
        {{ t('cloud.noDuplicatesFound') }}
      </div>

      <div v-else class="divide-y divide-[var(--card-border)]">
        <div v-for="group in duplicateGroups" :key="group.checksum" class="p-4 space-y-2">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span
              class="font-mono-code text-[var(--text-2xs)] text-[var(--muted-foreground)] truncate max-w-full"
              :title="group.checksum"
            >
              {{ t('cloud.checksumLabel', { checksum: group.checksum.slice(0, 16) }) }}
            </span>
            <span class="px-2 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border border-[var(--border)] bg-[var(--bg-subtle)] tabular-nums">
              {{ t('cloud.duplicateGroupCount', { count: group.count }) }}
            </span>
          </div>
          <ul class="space-y-1.5">
            <li
              v-for="ch in group.chapters"
              :key="ch.id"
              class="flex flex-wrap items-center justify-between gap-2 px-3 py-2 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--card-border)]"
            >
              <div class="min-w-0 flex-1">
                <RouterLink
                  :to="`/series/${ch.seriesId}`"
                  class="font-medium text-[var(--link)] hover:text-[var(--link-hover)] hover:underline"
                >
                  {{ ch.seriesTitle }}
                </RouterLink>
                <span class="mx-1.5 text-[var(--muted-foreground)]">·</span>
                <span class="text-[var(--foreground)]">{{ ch.title }}</span>
                <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] font-mono-code truncate">
                  {{ ch.libraryName }} / {{ ch.filename }}
                </div>
              </div>
              <span class="text-[var(--text-2xs)] px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] shrink-0">
                {{ ch.storageType === 'GDRIVE_ENC' ? 'GDrive' : 'Local' }}
              </span>
            </li>
          </ul>
        </div>
      </div>
    </div>

    <ConfirmModal
      :open="showEvictAllConfirm"
      :title="t('cloud.clearTheLocalCache')"
      :message="t('cloud.clearTheEntireLocalDecryptedCache')"
      :confirm-label="t('cloud.clearAll')"
      :danger="true"
      :loading="evicting"
      @confirm="confirmEvictAllCache"
      @cancel="!evicting && (showEvictAllConfirm = false)"
    />
  </div>
</template>
