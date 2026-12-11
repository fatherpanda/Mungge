<script setup lang="ts">
import { t } from '@/i18n'
import { formatDateTime, formatStorageType } from '@/utils/formatters'
import { onMounted, ref } from 'vue'
import { evictCache, getBackups, runBackupNow } from '@/api/admin'
import type { BackupItem } from '@/types/models'
import AppIcon from '@/components/AppIcon.vue'

const backups = ref<BackupItem[]>([])
const loading = ref(false)
const runningBackup = ref(false)
const runningEvict = ref(false)
const notice = ref<string | null>(null)

function formatMb(bytes: number): string {
  if (!bytes || bytes <= 0) return '0.0 MB'
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

async function loadBackups(): Promise<void> {
  loading.value = true
  try {
    backups.value = await getBackups()
  } catch {
    backups.value = []
  } finally {
    loading.value = false
  }
}

async function handleRunBackup(): Promise<void> {
  runningBackup.value = true
  notice.value = null
  try {
    const created = await runBackupNow()
    backups.value = [created, ...backups.value]
    notice.value = t('backup.createdAnEncryptedSqliteSnapshot')
  } catch {
    notice.value = t('backup.couldNotRunTheBackup')
  } finally {
    runningBackup.value = false
  }
}

async function handleRunEviction(): Promise<void> {
  runningEvict.value = true
  notice.value = null
  try {
    await evictCache('normal')
    notice.value = t('backup.ranLocalCacheEvictionImmediately')
  } catch {
    notice.value = t('backup.couldNotCleanUpTheCache')
  } finally {
    runningEvict.value = false
  }
}

onMounted(() => {
  void loadBackups()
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

    <!-- Scheduled Jobs -->
    <div class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] divide-y divide-[var(--card-border)]">
      <div class="p-4 flex flex-wrap items-center justify-between gap-3">
        <div class="space-y-0.5">
          <div class="font-semibold text-[var(--text-sm)]">
            {{ t('backup.encryptedSqliteBackups') }}
          </div>
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('backup.runsDailyAt0300KeepsTheLast') }}
          </div>
        </div>
        <button
          type="button"
          :disabled="runningBackup"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
          @click="handleRunBackup"
        >
          {{ runningBackup ? t('backup.backingUp') : t('backup.backUpNow') }}
        </button>
      </div>

      <div class="p-4 flex flex-wrap items-center justify-between gap-3">
        <div class="space-y-0.5">
          <div class="font-semibold text-[var(--text-sm)]">{{ t('backup.automaticLocalCacheCleanup') }}</div>
          <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('backup.runsEveryHour') }}
          </div>
        </div>
        <button
          type="button"
          :disabled="runningEvict"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium disabled:opacity-50"
          @click="handleRunEviction"
        >
          {{ runningEvict ? t('backup.cleaningUp') : t('backup.cleanUpNow') }}
        </button>
      </div>

      <div class="p-4 flex flex-wrap items-center justify-between gap-3">
        <div class="font-semibold text-[var(--text-sm)]">{{ t('backup.cleanUpIncompleteEncryptedFiles') }}</div>
        <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('backup.automaticScheduleEnabled') }}</span>
      </div>
    </div>

    <!-- Backup History -->
    <div class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] overflow-hidden">
      <div class="px-4 py-3 border-b border-[var(--border)] flex items-center justify-between">
        <h3 class="text-[var(--text-sm)] font-semibold">{{ t('backup.recentEncryptedDisasterRecoveryBackups') }}</h3>
        <button
          type="button"
          class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
          :title="t('common.refresh')"
          :aria-label="t('common.refresh')"
          @click="loadBackups"
        >
          <AppIcon name="refresh" :size="14" />
        </button>
      </div>

      <div class="divide-y divide-[var(--card-border)]">
        <div
          v-for="item in backups"
          :key="item.id"
          class="px-4 py-3 flex flex-wrap items-center justify-between gap-2"
        >
          <div class="min-w-0">
            <div class="font-mono-code text-[var(--text-xs)] truncate">{{ item.filename }}</div>
            <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
              {{ formatDateTime(item.createdAt) }} · {{ formatMb(item.sizeBytes) }} · {{ formatStorageType(item.storageType) }}
            </div>
          </div>
          <span
            class="px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border"
            :style="
              item.status === 'COMPLETED'
                ? {
                    backgroundColor: 'var(--success-subtle)',
                    color: 'var(--success-foreground)',
                    borderColor: 'var(--success-border)',
                  }
                : {
                    backgroundColor: 'var(--warning-subtle)',
                    color: 'var(--warning-foreground)',
                    borderColor: 'var(--warning-border)',
                  }
            "
          >
            {{ t(`backup.backupStatus.${item.status}`) }}
          </span>
        </div>

        <div
          v-if="!loading && backups.length === 0"
          class="px-4 py-8 text-center text-[var(--muted-foreground)]"
        >
          {{ t('backup.noBackupsYetSelectBackUpNowTo') }}
        </div>
      </div>
    </div>
  </div>
</template>
