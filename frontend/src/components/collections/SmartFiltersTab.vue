<script setup lang="ts">
import { t } from '@/i18n'
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import { reorderSmartFilters, updateSmartFilter } from '@/api/library'
import { useLibraryStore } from '@/stores/library'
import type { AgeRating, PublicationStatus, SmartFilterCriteria, SmartFilterItem } from '@/types/models'

defineProps<{
  loading: boolean
}>()

const emit = defineEmits<{
  requestDelete: [filter: SmartFilterItem]
  feedback: [message: string]
  error: [message: string]
  clearNotices: []
}>()

const statusLabels = computed<Record<PublicationStatus, string>>(() => ({
  ONGOING: t('metadata.ongoing'),
  COMPLETED: t('metadata.completed'),
  HIATUS: t('metadata.hiatus'),
}))

const ageLabels = computed<Record<AgeRating, string>>(() => ({
  EVERYONE: t('metadata.everyone'),
  TEEN: t('smartFilters.ages15'),
  MATURE: t('smartFilters.ages17'),
  ADULT: t('metadata.adult'),
}))

const readStatusLabels = computed<Record<string, string>>(() => ({
  UNREAD: t('smartFilters.unread'),
  READING: t('smartFilters.reading'),
  COMPLETED: t('readingLists.finished'),
}))

const sortLabels = computed<Record<string, string>>(() => ({
  recent: t('smartFilters.newestFirst'),
  title: t('smartFilters.byTitle'),
  progress: t('smartFilters.byProgress'),
}))

const router = useRouter()
const libraryStore = useLibraryStore()

const smartFilters = computed(() => libraryStore.smartFilters)

function formatSmartFilterChips(criteria: SmartFilterCriteria): string[] {
  const chips: string[] = []
  if (criteria.libraryId != null) {
    const libName =
      libraryStore.libraries.find((lib) => lib.id === criteria.libraryId)?.name ??
      `#${criteria.libraryId}`
    chips.push(t('smartFilters.librarySummary', { libName }))
  }
  if (criteria.readStatus && criteria.readStatus !== 'ALL') {
    chips.push(t('smartFilters.readingSummary', { readStatus: readStatusLabels.value[criteria.readStatus] ?? criteria.readStatus }))
  }
  if (criteria.statuses && criteria.statuses.length > 0) {
    chips.push(
      t('smartFilters.statusSummary', { statuses: criteria.statuses.map((s) => statusLabels.value[s] ?? s).join(', ') }),
    )
  }
  if (criteria.ageRatings && criteria.ageRatings.length > 0) {
    chips.push(
      t('smartFilters.ratingSummary', { ratings: criteria.ageRatings.map((a) => ageLabels.value[a] ?? a).join(', ') }),
    )
  }
  if (criteria.tags && criteria.tags.length > 0) {
    chips.push(t('smartFilters.tagSummary', { tags: criteria.tags.map((t) => `#${t}`).join(', ') }))
  }
  if (criteria.creator?.trim()) chips.push(`${t('libraryFilters.creator')} · ${criteria.creator.trim()}`)
  if (criteria.query && criteria.query.trim()) {
    chips.push(t('smartFilters.searchSummary', { query: criteria.query.trim() }))
  }
  if (criteria.cacheOnly) {
    chips.push(t('smartFilters.localCacheOnly'))
  }
  if (criteria.sort) {
    chips.push(t('smartFilters.sortSummary', { sort: sortLabels.value[criteria.sort] ?? criteria.sort }))
  }
  if (chips.length === 0) {
    chips.push(t('smartFilters.allCriteria'))
  }
  return chips
}

async function handleTogglePinSmartFilter(filter: SmartFilterItem): Promise<void> {
  emit('clearNotices')
  try {
    const nextPinned = !filter.pinned
    await updateSmartFilter(filter.id, { pinned: nextPinned })
    await libraryStore.fetchSmartFilters()
    emit(
      'feedback',
      nextPinned
        ? t('smartFilters.pinnedToTheDashboard', { name: filter.name })
        : t('smartFilters.unpinnedFromTheDashboard', { name: filter.name }),
    )
  } catch {
    emit('error', t('smartFilters.couldNotUpdateTheSmartFilterPin'))
  }
}

async function handleMoveSmartFilter(index: number, direction: -1 | 1): Promise<void> {
  const list = libraryStore.smartFilters
  const targetIndex = index + direction
  if (targetIndex < 0 || targetIndex >= list.length) return
  emit('clearNotices')

  const ids = list.map((f) => f.id)
  const currentId = ids[index]
  const targetId = ids[targetIndex]
  if (currentId === undefined || targetId === undefined) return
  ids[index] = targetId
  ids[targetIndex] = currentId

  try {
    const updated = await reorderSmartFilters(ids)
    libraryStore.smartFilters = updated
  } catch {
    emit('error', t('smartFilters.couldNotReorderSmartFilters'))
  }
}

function openSmartFilterInLibrary(filterId: number): void {
  void router.push({ path: '/library', query: { smartFilterId: String(filterId) } })
}
</script>

<template>
  <div class="space-y-4">
    <div
      v-if="smartFilters.length > 0"
      class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] divide-y divide-[var(--card-border)]"
    >
      <div
        v-for="(filter, idx) in smartFilters"
        :key="filter.id"
        class="p-4 flex flex-wrap items-center justify-between gap-3"
      >
        <div class="min-w-0 flex-1 space-y-1.5">
          <div class="flex items-center gap-2 min-w-0">
            <span class="font-semibold text-[var(--text-sm)] truncate">{{ filter.name }}</span>
            <span
              v-if="filter.pinned"
              class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium shrink-0"
              style="
                background-color: var(--primary-subtle);
                border-color: var(--primary-border);
                color: var(--link);
              "
            >
              {{ t('smartFilters.pinnedToDashboard') }}
            </span>
          </div>
          <div class="flex flex-wrap items-center gap-1.5">
            <span
              v-for="(chip, cIdx) in formatSmartFilterChips(filter.criteria)"
              :key="cIdx"
              class="px-2 py-0.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--card-border)] text-[var(--text-2xs)] text-[var(--muted-foreground)]"
            >
              {{ chip }}
            </span>
          </div>
        </div>

        <div class="flex flex-wrap items-center gap-1.5 shrink-0">
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors"
            :class="
              filter.pinned
                ? 'bg-[var(--primary-subtle)] border-[var(--primary-border)] text-[var(--link)]'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            :title="filter.pinned ? t('smartFilters.unpinFromDashboard') : t('smartFilters.pinToDashboard')"
            :aria-label="filter.pinned ? t('smartFilters.unpinFromDashboard') : t('smartFilters.pinToDashboard')"
            @click="handleTogglePinSmartFilter(filter)"
          >
            <AppIcon name="pin" :size="14" />
          </button>
          <button
            type="button"
            :disabled="idx === 0"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
            :title="t('readingLists.moveUp')"
            :aria-label="t('readingLists.moveUp')"
            @click="handleMoveSmartFilter(idx, -1)"
          >
            <AppIcon name="chevron-up" :size="14" />
          </button>
          <button
            type="button"
            :disabled="idx === smartFilters.length - 1"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-40 disabled:cursor-not-allowed"
            :title="t('readingLists.moveDown')"
            :aria-label="t('readingLists.moveDown')"
            @click="handleMoveSmartFilter(idx, 1)"
          >
            <AppIcon name="chevron-down" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
            :title="t('smartFilters.openInLibrary')"
            :aria-label="t('smartFilters.openInLibrary')"
            @click="openSmartFilterInLibrary(filter.id)"
          >
            <AppIcon name="external-link" :size="14" />
          </button>
          <button
            type="button"
            class="w-9 h-9 sm:w-7 sm:h-7 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center"
            :title="t('common.delete')"
            :aria-label="t('common.delete')"
            @click="emit('requestDelete', filter)"
          >
            <AppIcon name="trash" :size="14" />
          </button>
        </div>
      </div>
    </div>

    <div
      v-else-if="!loading"
      class="p-8 text-center rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] space-y-3"
    >
      <p>{{ t('smartFilters.noSmartFiltersSaved') }}</p>
      <div>
        <RouterLink
          to="/library"
          class="inline-flex items-center px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
        >
          {{ t('smartFilters.goToLibrary') }}
        </RouterLink>
      </div>
    </div>
  </div>
</template>
