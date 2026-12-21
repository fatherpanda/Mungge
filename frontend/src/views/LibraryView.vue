<script setup lang="ts">
import { t } from '@/i18n'
import { isAxiosError } from 'axios'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import LibraryBulkEditModal, {
  type LibraryBulkEditSubmitPayload,
} from '@/components/library/LibraryBulkEditModal.vue'
import LibraryFilterBar from '@/components/library/LibraryFilterBar.vue'
import { createSmartFilter, getCoverImageUrl, updateSeriesInBulk } from '@/api/library'
import { useAuthStore } from '@/stores/auth'
import { getTitleIndexLabel, useLibraryStore, type LibrarySortKey } from '@/stores/library'
import { formatAgeRating, formatPublicationStatus } from '@/utils/formatters'
import type {
  AgeRating,
  LibraryViewMode,
  PublicationStatus,
  ReadStatusFilter,
  Series,
  SmartFilterCriteria,
  SmartFilterItem,
} from '@/types/models'

const VIEW_MODE_KEY = 'manhwa-cloud-library-view'
const DENSITY_KEY = 'manhwa-cloud-library-density'

const route = useRoute()
const router = useRouter()
const libraryStore = useLibraryStore()
const authStore = useAuthStore()

const selectMode = ref(false)
const selectedIds = ref<number[]>([])
const actionNotice = ref<string | null>(null)
const errorMessage = ref<string | null>(null)
const bulkEditTargets = ref<number[]>([])
const bulkEditError = ref<string | null>(null)
const savingBulkEdit = ref(false)

const savedViewMode = ref<LibraryViewMode | null>(null)
const viewMode = computed(() => savedViewMode.value ?? authStore.defaultLibraryView)
const gridDensity = ref<'normal' | 'compact'>('normal')
const filterPanelOpen = ref(false)
const selectedStatuses = ref<PublicationStatus[]>([])
const selectedAgeRatings = ref<AgeRating[]>([])
const selectedTags = ref<string[]>([])
const selectedSmartFilterId = ref<number | null>(null)

const newSmartFilterName = ref('')
const newSmartFilterPinned = ref(true)
const savingSmartFilter = ref(false)

let isApplyingSmartFilter = false
let searchDebounceTimer: ReturnType<typeof setTimeout> | null = null

const availableTags = computed<string[]>(() => {
  const tagSet = new Set<string>()
  for (const s of libraryStore.seriesList) {
    if (s.tags) {
      for (const t of s.tags) {
        tagSet.add(t)
      }
    }
  }
  return Array.from(tagSet).sort((a, b) => a.localeCompare(b, 'ko'))
})

const activeFilterCount = computed(() => {
  let count = 0
  if (libraryStore.readStatus !== 'ALL') count += 1
  if (libraryStore.creatorQuery.trim()) count += 1
  count += selectedStatuses.value.length
  count += selectedAgeRatings.value.length
  count += selectedTags.value.length
  return count
})

const displayedSeries = computed<Series[]>(() => {
  return libraryStore.filteredSeries.filter((s) => {
    if (
      selectedStatuses.value.length > 0 &&
      !selectedStatuses.value.includes(s.publicationStatus)
    ) {
      return false
    }
    if (
      selectedAgeRatings.value.length > 0 &&
      !selectedAgeRatings.value.includes(s.ageRating)
    ) {
      return false
    }
    if (selectedTags.value.length > 0) {
      const lowerTags = (s.tags ?? []).map((tag) => tag.trim().toLowerCase())
      if (!selectedTags.value.every((t) => lowerTags.includes(t.trim().toLowerCase()))) {
        return false
      }
    }
    return true
  })
})

const displayedSeriesEntries = computed(() =>
  displayedSeries.value.map((series) => ({
    series,
    coverUrl: getCoverImageUrl(series.coverPath, series.updatedAt),
  })),
)

const titleIndex = computed(() => {
  const targets = new Map<string, number>()
  if (libraryStore.sortBy === 'title') {
    for (const series of displayedSeries.value) {
      const label = getTitleIndexLabel(series)
      if (!targets.has(label)) targets.set(label, series.id)
    }
  }
  return [...targets].map(([label, seriesId]) => ({ label, targetId: `library-series-${seriesId}` }))
})

function jumpToTitle(targetId: string): void {
  document.getElementById(targetId)?.scrollIntoView({ block: 'start', inline: 'nearest' })
}

const gridClass = computed(() =>
  gridDensity.value === 'compact'
    ? 'grid-cols-3 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-7 xl:grid-cols-8 2xl:grid-cols-10 gap-3'
    : 'grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 2xl:grid-cols-7 gap-4',
)

const isManualFlatLibrary = computed(
  () => libraryStore.activeLibrary?.groupingMode === 'MANUAL_FLAT',
)

const pageTitle = computed(() => libraryStore.activeLibrary?.name ?? t('navigation.allTitles'))

function toggleSelection(seriesId: number): void {
  if (selectedIds.value.includes(seriesId)) {
    selectedIds.value = selectedIds.value.filter((id) => id !== seriesId)
  } else {
    selectedIds.value = [...selectedIds.value, seriesId]
  }
}

function clearSelection(): void {
  selectedIds.value = []
  selectMode.value = false
}

function setViewMode(mode: LibraryViewMode): void {
  savedViewMode.value = mode
  try {
    localStorage.setItem(VIEW_MODE_KEY, mode)
  } catch {
    // 무시
  }
}

function setGridDensity(density: 'normal' | 'compact'): void {
  gridDensity.value = density
  try {
    localStorage.setItem(DENSITY_KEY, density)
  } catch {
    // 무시
  }
}

function clearSelectedSmartFilter(): void {
  if (isApplyingSmartFilter) return
  selectedSmartFilterId.value = null
  if (route.query.smartFilterId) {
    void router.replace({ query: { ...route.query, smartFilterId: undefined } })
  }
}

function setReadStatus(status: ReadStatusFilter): void {
  libraryStore.readStatus = status
  clearSelectedSmartFilter()
}

function clearStatuses(): void {
  selectedStatuses.value = []
  clearSelectedSmartFilter()
}

function toggleStatus(status: PublicationStatus): void {
  if (selectedStatuses.value.includes(status)) {
    selectedStatuses.value = selectedStatuses.value.filter((s) => s !== status)
  } else {
    selectedStatuses.value = [...selectedStatuses.value, status]
  }
  clearSelectedSmartFilter()
}

function clearAgeRatings(): void {
  selectedAgeRatings.value = []
  clearSelectedSmartFilter()
}

function toggleAgeRating(rating: AgeRating): void {
  if (selectedAgeRatings.value.includes(rating)) {
    selectedAgeRatings.value = selectedAgeRatings.value.filter((r) => r !== rating)
  } else {
    selectedAgeRatings.value = [...selectedAgeRatings.value, rating]
  }
  clearSelectedSmartFilter()
}

function toggleTag(tag: string): void {
  if (selectedTags.value.includes(tag)) {
    selectedTags.value = selectedTags.value.filter((t) => t !== tag)
  } else {
    selectedTags.value = [...selectedTags.value, tag]
  }
  clearSelectedSmartFilter()
}

function buildCurrentCriteria(): SmartFilterCriteria {
  return {
    libraryId: libraryStore.activeLibraryId,
    query: libraryStore.searchQuery.trim() || null,
    creator: libraryStore.creatorQuery.trim() || undefined,
    statuses: selectedStatuses.value.length > 0 ? [...selectedStatuses.value] : undefined,
    ageRatings: selectedAgeRatings.value.length > 0 ? [...selectedAgeRatings.value] : undefined,
    tags: selectedTags.value.length > 0 ? [...selectedTags.value] : undefined,
    readStatus: libraryStore.readStatus !== 'ALL' ? libraryStore.readStatus : undefined,
    cacheOnly: libraryStore.cacheOnly || undefined,
    sort: libraryStore.sortBy,
  }
}

async function applySmartFilter(sf: SmartFilterItem, syncQuery = false): Promise<void> {
  if (searchDebounceTimer) {
    clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
  isApplyingSmartFilter = true
  try {
    selectedSmartFilterId.value = sf.id
    const c = sf.criteria
    libraryStore.setActiveLibrary(c.libraryId ?? null)
    libraryStore.setSearchQuery(c.query ?? '')
    libraryStore.creatorQuery = c.creator ?? ''
    selectedStatuses.value = c.statuses ? [...c.statuses] : []
    selectedAgeRatings.value = c.ageRatings ? [...c.ageRatings] : []
    selectedTags.value = c.tags ? [...c.tags] : []
    libraryStore.readStatus = c.readStatus ?? 'ALL'
    libraryStore.cacheOnly = Boolean(c.cacheOnly)
    libraryStore.sortBy = c.sort ?? 'recent'
    selectedIds.value = []
    if (!isManualFlatLibrary.value) {
      selectMode.value = false
    }
    await nextTick()
  } finally {
    isApplyingSmartFilter = false
  }
  if (syncQuery) {
    void router.replace({ query: { ...route.query, smartFilterId: String(sf.id) } })
  }
  await loadSeries()
}

function onSmartFilterSelect(id: number | null): void {
  if (id === null) {
    selectedSmartFilterId.value = null
    if (route.query.smartFilterId) {
      void router.replace({ query: { ...route.query, smartFilterId: undefined } })
    }
    return
  }
  const sf = libraryStore.smartFilters.find((f) => f.id === id)
  if (sf) {
    void applySmartFilter(sf, true)
  }
}

async function handleSaveSmartFilter(): Promise<void> {
  const name = newSmartFilterName.value.trim()
  if (!name || savingSmartFilter.value) return
  savingSmartFilter.value = true
  errorMessage.value = null
  actionNotice.value = null
  try {
    const created = await createSmartFilter({
      name,
      pinned: newSmartFilterPinned.value,
      criteria: buildCurrentCriteria(),
    })
    await libraryStore.fetchSmartFilters()
    selectedSmartFilterId.value = created.id
    newSmartFilterName.value = ''
    newSmartFilterPinned.value = true
    actionNotice.value = t('library.filterSaved', { name: created.name })
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorMessage.value = t('library.aSmartFilterWithThatNameAlreadyExists')
    } else {
      errorMessage.value = t('library.couldNotSaveTheSmartFilter')
    }
  } finally {
    savingSmartFilter.value = false
  }
}

async function resetAllFilters(): Promise<void> {
  if (searchDebounceTimer) {
    clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
  isApplyingSmartFilter = true
  try {
    selectedStatuses.value = []
    selectedAgeRatings.value = []
    selectedTags.value = []
    selectedSmartFilterId.value = null
    libraryStore.resetFilters()
    clearSelection()
    await nextTick()
  } finally {
    isApplyingSmartFilter = false
  }
  if (route.query.smartFilterId) {
    void router.replace({ query: { ...route.query, smartFilterId: undefined } })
  }
  await loadSeries()
}

function getCloudSyncBadge(series: Series): { label: string; color: string } {
  const total = series.totalChapters ?? 0
  const synced = series.cloudSyncedChapters ?? 0
  if (total > 0 && synced >= total) {
    return { label: t('library.fullySynced'), color: '#22c55e' }
  }
  if (total > 0 && synced > 0) {
    return { label: t('library.partial', { synced, total }), color: '#eab308' }
  }
  return { label: t('common.localOnly'), color: '#ef4444' }
}

function openBulkEdit(): void {
  bulkEditTargets.value = [...selectedIds.value]
  bulkEditError.value = null
}

function closeBulkEdit(): void {
  if (!savingBulkEdit.value) bulkEditTargets.value = []
}

async function saveBulkEdit(payload: LibraryBulkEditSubmitPayload): Promise<void> {
  if (savingBulkEdit.value || bulkEditTargets.value.length === 0) return
  savingBulkEdit.value = true
  bulkEditError.value = null
  try {
    const updatedCount = await updateSeriesInBulk({
      seriesIds: bulkEditTargets.value,
      author: payload.author,
      publicationStatus: payload.publicationStatus,
      addTags: payload.addTags,
      removeTags: payload.removeTags,
    })
    bulkEditTargets.value = []
    clearSelection()
    await loadSeries()
    actionNotice.value = t('library.updatedMetadataForTitles', { updatedCount }, updatedCount)
  } catch (error) {
    bulkEditError.value = isAxiosError(error) && error.response?.status === 404
      ? t('library.someSelectedTitlesHaveBeenDeletedRefreshThe')
      : t('library.couldNotSaveTitleInformation')
  } finally {
    savingBulkEdit.value = false
  }
}

function openSeries(series: Series): void {
  void router.push(`/series/${series.id}`)
}

function toggleSelectMode(): void {
  selectMode.value = !selectMode.value
  if (!selectMode.value) selectedIds.value = []
}

function onSortSelect(sort: LibrarySortKey): void {
  libraryStore.sortBy = sort
}

async function loadSeries(): Promise<void> {
  errorMessage.value = null
  try {
    await libraryStore.fetchSeries()
  } catch {
    errorMessage.value = t('library.couldNotLoadTheLibrary')
  }
}

async function loadMoreSeries(): Promise<void> {
  errorMessage.value = null
  try {
    await libraryStore.fetchMoreSeries()
  } catch {
    errorMessage.value = t('library.couldNotLoadTheLibrary')
  }
}

watch(
  () => [
    libraryStore.activeLibraryId,
    libraryStore.cacheOnly,
    libraryStore.readStatus,
    libraryStore.sortBy,
  ],
  () => {
    if (isApplyingSmartFilter) return
    clearSelectedSmartFilter()
    selectedIds.value = []
    if (!isManualFlatLibrary.value) {
      selectMode.value = false
    }
    void loadSeries()
  },
)

watch(
  [() => libraryStore.searchQuery, () => libraryStore.creatorQuery],
  () => {
    if (isApplyingSmartFilter) return
    clearSelectedSmartFilter()
    if (searchDebounceTimer) {
      clearTimeout(searchDebounceTimer)
    }
    searchDebounceTimer = setTimeout(() => {
      searchDebounceTimer = null
      void loadSeries()
    }, 250)
  },
)

watch(
  () => route.query.smartFilterId,
  (raw) => {
    if (!raw) {
      selectedSmartFilterId.value = null
      return
    }
    const id = Number(raw)
    if (!Number.isFinite(id) || id <= 0) return
    if (selectedSmartFilterId.value === id) return
    const sf = libraryStore.smartFilters.find((f) => f.id === id)
    if (sf) {
      void applySmartFilter(sf, false)
    }
  },
)

onMounted(async () => {
  try {
    const savedView = localStorage.getItem(VIEW_MODE_KEY)
    if (savedView === 'grid' || savedView === 'list') {
      savedViewMode.value = savedView
    }
    const savedDensity = localStorage.getItem(DENSITY_KEY)
    if (savedDensity === 'normal' || savedDensity === 'compact') {
      gridDensity.value = savedDensity
    }
  } catch {
    // 무시
  }
  await Promise.all([
    libraryStore.libraries.length === 0 ? libraryStore.fetchLibraries().catch(() => {}) : Promise.resolve(),
    libraryStore.fetchSmartFilters().catch(() => {}),
  ])

  const queryFilterId = Number(route.query.smartFilterId)
  if (Number.isFinite(queryFilterId) && queryFilterId > 0) {
    const sf = libraryStore.smartFilters.find((f) => f.id === queryFilterId)
    if (sf) {
      await applySmartFilter(sf, false)
      return
    }
  }
  await loadSeries()
})

onUnmounted(() => {
  if (searchDebounceTimer) {
    clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
})
</script>

<template>
  <section class="space-y-5 pb-28 sm:pb-20">
    <LibraryFilterBar
      :page-title="pageTitle"
      :active-library="libraryStore.activeLibrary"
      :active-library-id="libraryStore.activeLibraryId"
      :libraries="libraryStore.libraries"
      :smart-filters="libraryStore.smartFilters"
      :selected-smart-filter-id="selectedSmartFilterId"
      :sort-by="libraryStore.sortBy"
      :cache-only="libraryStore.cacheOnly"
      :search-query="libraryStore.searchQuery"
      :creator-query="libraryStore.creatorQuery"
      :is-admin="authStore.isAdmin"
      :select-mode="selectMode"
      :filter-panel-open="filterPanelOpen"
      :active-filter-count="activeFilterCount"
      :view-mode="viewMode"
      :grid-density="gridDensity"
      :read-status="libraryStore.readStatus"
      :selected-statuses="selectedStatuses"
      :selected-age-ratings="selectedAgeRatings"
      :selected-tags="selectedTags"
      :available-tags="availableTags"
      :displayed-count="displayedSeries.length"
      :filtered-count="libraryStore.filteredSeries.length"
      :new-smart-filter-name="newSmartFilterName"
      :new-smart-filter-pinned="newSmartFilterPinned"
      :saving-smart-filter="savingSmartFilter"
      @select-smart-filter="onSmartFilterSelect"
      @select-library="libraryStore.setActiveLibrary"
      @update-sort="onSortSelect"
      @update-cache-only="(val) => (libraryStore.cacheOnly = val)"
      @update-search-query="libraryStore.setSearchQuery"
      @update-creator-query="libraryStore.creatorQuery = $event"
      @toggle-select-mode="toggleSelectMode"
      @toggle-filter-panel="filterPanelOpen = !filterPanelOpen"
      @set-view-mode="setViewMode"
      @set-grid-density="setGridDensity"
      @reset-all-filters="resetAllFilters"
      @set-read-status="setReadStatus"
      @clear-statuses="clearStatuses"
      @toggle-status="toggleStatus"
      @clear-age-ratings="clearAgeRatings"
      @toggle-age-rating="toggleAgeRating"
      @toggle-tag="toggleTag"
      @update:new-smart-filter-name="(val) => (newSmartFilterName = val)"
      @update:new-smart-filter-pinned="(val) => (newSmartFilterPinned = val)"
      @save-smart-filter="handleSaveSmartFilter"
    >
      <template #notices>
        <div
          v-if="actionNotice"
          class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)] flex items-center justify-between gap-2"
          style="
            background-color: var(--info-subtle);
            border-color: var(--info-border);
            color: var(--info-foreground);
          "
        >
          <span>{{ actionNotice }}</span>
          <button
            type="button"
            class="p-1 rounded-[var(--radius-sm)] hover:bg-black/10 shrink-0"
            :title="t('common.close')"
            :aria-label="t('common.close')"
            @click="actionNotice = null"
          >
            <AppIcon name="close" :size="14" />
          </button>
        </div>

        <div
          v-if="errorMessage"
          class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
          style="
            background-color: var(--danger-subtle);
            border-color: var(--danger-border);
            color: var(--danger-foreground);
          "
        >
          {{ errorMessage }}
        </div>
      </template>
    </LibraryFilterBar>

    <!-- Series Grid View -->
    <div v-if="displayedSeries.length > 0" class="flex items-start gap-2 sm:gap-3">
      <div
        v-if="viewMode === 'grid'"
        class="grid min-w-0 flex-1"
        :class="gridClass"
      >
        <SeriesCard
          v-for="{ series, coverUrl } in displayedSeriesEntries"
          :key="series.id"
          :id="`library-series-${series.id}`"
          class="scroll-mt-[calc(var(--header-height)+1rem)]"
          :variant="gridDensity === 'compact' ? 'compact' : 'default'"
          :series="series"
          :cover-url="coverUrl"
          :subtitle="series.author || ''"
          :selectable="selectMode"
          :selected="selectedIds.includes(series.id)"
          :is-loose-volume="isManualFlatLibrary"
          :action-label="t('library.viewDetails')"
          @open="openSeries(series)"
          @open-detail="openSeries(series)"
          @toggle-select="toggleSelection"
        />
      </div>

      <!-- Series List (Table) View -->
      <div
        v-else
        tabindex="0"
        role="region"
        :aria-label="t('library.libraryTitlesTable')"
        class="min-w-0 flex-1 overflow-x-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--focus-ring)]"
      >
        <table class="w-full text-left border-collapse text-[var(--text-xs)]">
          <thead class="sticky top-0 z-10 bg-[var(--sidebar)] border-b border-[var(--border)] text-[var(--muted-foreground)]">
            <tr>
              <th v-if="selectMode" class="w-10 px-3 py-2.5 text-center">{{ t('common.select') }}</th>
              <th class="w-14 px-3 py-2.5">{{ t('common.cover') }}</th>
              <th class="px-3 py-2.5">{{ t('library.titleAuthor') }}</th>
              <th class="px-3 py-2.5 whitespace-nowrap">{{ t('library.statusRating') }}</th>
              <th class="px-3 py-2.5 whitespace-nowrap text-right">{{ t('library.length') }}</th>
              <th class="px-3 py-2.5 whitespace-nowrap">{{ t('library.sync') }}</th>
              <th class="px-3 py-2.5 whitespace-nowrap text-right">{{ t('library.updated') }}</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-[var(--card-border)]">
            <tr
              v-for="{ series, coverUrl } in displayedSeriesEntries"
              :key="series.id"
              :id="`library-series-${series.id}`"
              tabindex="0"
              class="cursor-pointer scroll-mt-[calc(var(--header-height)+1rem)] transition-colors"
              :class="
                selectMode && selectedIds.includes(series.id)
                  ? 'bg-[var(--primary-subtle)]'
                  : 'hover:bg-[var(--card-hover)]'
              "
              @click="selectMode ? toggleSelection(series.id) : openSeries(series)"
              @keydown.enter.self="selectMode ? toggleSelection(series.id) : openSeries(series)"
              @keydown.space.self.prevent="selectMode ? toggleSelection(series.id) : openSeries(series)"
            >
              <td v-if="selectMode" class="px-3 py-2 text-center" @click.stop>
                <input
                  type="checkbox"
                  :checked="selectedIds.includes(series.id)"
                  :aria-label="t('seriesCard.select', { title: series.title })"
                  class="accent-[var(--primary)]"
                  @change="toggleSelection(series.id)"
                />
              </td>
              <td class="px-3 py-2">
                <div class="w-9 h-[54px] rounded-[var(--radius-sm)] overflow-hidden bg-[var(--bg-subtle)] border border-[var(--card-border)]">
                  <img
                    v-if="coverUrl"
                    :src="coverUrl"
                    :alt="series.title"
                    loading="lazy"
                    class="w-full h-full object-cover"
                  />
                </div>
              </td>
              <td class="px-3 py-2 min-w-[180px]">
                <div class="font-semibold text-[var(--foreground)] line-clamp-1">{{ series.title }}</div>
                <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] line-clamp-1 mt-0.5">
                  {{ series.author || t('library.unknownAuthor') }}
                </div>
              </td>
              <td class="px-3 py-2 whitespace-nowrap text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                {{ formatPublicationStatus(series.publicationStatus) }} · {{ formatAgeRating(series.ageRating) }}
              </td>
              <td class="px-3 py-2 whitespace-nowrap text-right tabular-nums text-[var(--muted-foreground)]">
                <span v-if="series.totalChapters !== undefined">{{ t('library.volumeCountWithDivider', { totalChapters: series.totalChapters }, series.totalChapters) }} </span>
                {{ series.totalPages }}p
              </td>
              <td class="px-3 py-2 whitespace-nowrap">
                <span class="inline-flex items-center gap-1.5 text-[var(--text-2xs)]">
                  <span
                    class="w-2 h-2 rounded-full"
                    :style="{ backgroundColor: getCloudSyncBadge(series).color }"
                  />
                  <span class="text-[var(--muted-foreground)]">{{ getCloudSyncBadge(series).label }}</span>
                </span>
              </td>
              <td class="px-3 py-2 whitespace-nowrap text-right tabular-nums text-[var(--text-2xs)] text-[var(--subtle-foreground)]">
                {{ series.updatedAt.slice(0, 10) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <nav
        v-if="titleIndex.length > 0"
        :aria-label="t('library.titleIndex')"
        class="no-scrollbar sticky top-[calc(var(--header-height)+1rem)] flex max-h-[calc(100dvh-var(--header-height)-2rem)] shrink-0 flex-col overflow-y-auto overscroll-contain"
      >
        <button
          v-for="{ label, targetId } in titleIndex"
          :key="label"
          type="button"
          :aria-label="label === '#' ? t('library.jumpToTitlesBeginningWithNumbersOrSymbols') : t('library.jumpToLetter', { label })"
          :aria-controls="targetId"
          class="min-h-8 min-w-8 shrink-0 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-semibold text-[var(--muted-foreground)] hover:bg-[var(--card-hover)] hover:text-[var(--foreground)] focus-visible:bg-[var(--card-hover)]"
          @click="jumpToTitle(targetId)"
        >
          {{ label }}
        </button>
      </nav>
    </div>

    <div
      v-else-if="!libraryStore.loading"
      class="p-10 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-center text-[var(--text-xs)] text-[var(--muted-foreground)]"
    >
      {{ t('library.noTitlesMatchYourFilters') }}
    </div>

    <div
      v-if="libraryStore.seriesHasMore"
      class="flex flex-col items-center gap-2 pt-2"
    >
      <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
        {{ t('library.loadedProgress', { loaded: libraryStore.seriesList.length, total: libraryStore.seriesTotalCount }) }}
      </p>
      <button
        type="button"
        :disabled="libraryStore.seriesLoadingMore || libraryStore.seriesLoading"
        class="px-5 py-2 rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--text-xs)] font-medium text-[var(--foreground)] disabled:opacity-50"
        @click="loadMoreSeries"
      >
        {{ libraryStore.seriesLoadingMore ? t('common.loading') : t('library.loadMore') }}
      </button>
    </div>

    <!-- Selection actions -->
    <div
      v-if="selectMode && selectedIds.length > 0"
      class="fixed bottom-[calc(1.25rem+env(safe-area-inset-bottom))] left-1/2 -translate-x-1/2 z-[var(--z-action-bar)] w-[calc(100%-32px)] max-w-[680px] rounded-[var(--radius-xl)] bg-[var(--elevated)] border border-[var(--border-strong)] shadow-[var(--shadow-modal)] px-3.5 py-2.5 flex flex-wrap items-center justify-between gap-2 text-[var(--text-xs)]"
    >
      <div class="flex items-center gap-2">
        <span
          class="px-2 py-1 rounded-[var(--radius-sm)] font-semibold tabular-nums"
          style="background-color: var(--primary-subtle); color: var(--link)"
        >
          {{ t('library.selectedCount', { length: selectedIds.length }) }}
        </span>
        <button
          v-if="authStore.isAdmin"
          type="button"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
          @click="openBulkEdit"
        >
          {{ t('library.bulkEditMetadata') }}
        </button>
      </div>
      <button
        type="button"
        class="w-7 h-7 rounded-[var(--radius-sm)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center"
        :title="t('library.clearSelection')"
        :aria-label="t('library.clearSelection')"
        @click="clearSelection"
      >
        <AppIcon name="close" :size="14" />
      </button>
    </div>

    <LibraryBulkEditModal
      :open="bulkEditTargets.length > 0"
      :target-count="bulkEditTargets.length"
      :saving="savingBulkEdit"
      :error="bulkEditError"
      @close="closeBulkEdit"
      @submit="saveBulkEdit"
    />
  </section>
</template>
