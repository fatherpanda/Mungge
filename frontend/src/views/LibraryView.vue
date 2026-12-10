<script setup lang="ts">
import { isAxiosError } from 'axios'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import AppIcon from '@/components/AppIcon.vue'
import { createSmartFilter, getCoverImageUrl, updateSeriesInBulk } from '@/api/library'
import { useAuthStore } from '@/stores/auth'
import { getTitleIndexLabel, useLibraryStore, type LibrarySortKey } from '@/stores/library'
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

const READ_STATUS_OPTIONS: Array<{ value: ReadStatusFilter; label: string }> = [
  { value: 'ALL', label: '전체' },
  { value: 'UNREAD', label: '안 읽음' },
  { value: 'READING', label: '읽는 중' },
  { value: 'COMPLETED', label: '완독' },
]

const PUBLICATION_STATUS_OPTIONS: Array<{ value: PublicationStatus; label: string }> = [
  { value: 'ONGOING', label: '연재중' },
  { value: 'COMPLETED', label: '완결' },
  { value: 'HIATUS', label: '휴재' },
]

const AGE_RATING_OPTIONS: Array<{ value: AgeRating; label: string }> = [
  { value: 'EVERYONE', label: '전체이용가' },
  { value: 'TEEN', label: '15세' },
  { value: 'MATURE', label: '17세' },
  { value: 'ADULT', label: '성인' },
]

const route = useRoute()
const router = useRouter()
const libraryStore = useLibraryStore()
const authStore = useAuthStore()

const selectMode = ref(false)
const selectedIds = ref<number[]>([])
const actionNotice = ref<string | null>(null)
const errorMessage = ref<string | null>(null)
const bulkEditTargets = ref<number[]>([])
const bulkAuthorEnabled = ref(false)
const bulkAuthor = ref('')
const bulkPublicationStatus = ref<PublicationStatus | ''>('')
const bulkAddTags = ref('')
const bulkRemoveTags = ref('')
const bulkEditError = ref<string | null>(null)
const savingBulkEdit = ref(false)
const canSaveBulkEdit = computed(() => bulkAuthorEnabled.value || bulkPublicationStatus.value !== '' ||
  splitTags(bulkAddTags.value).length > 0 || splitTags(bulkRemoveTags.value).length > 0)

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

const pageTitle = computed(() => libraryStore.activeLibrary?.name ?? '전체 서재')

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

function onSmartFilterSelect(event: Event): void {
  const val = (event.target as HTMLSelectElement).value
  if (!val) {
    selectedSmartFilterId.value = null
    if (route.query.smartFilterId) {
      void router.replace({ query: { ...route.query, smartFilterId: undefined } })
    }
    return
  }
  const id = Number(val)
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
    actionNotice.value = `"${created.name}" 스마트 필터가 저장되었습니다.`
  } catch (err) {
    if (isAxiosError(err) && err.response?.status === 409) {
      errorMessage.value = '동일한 이름의 스마트 필터가 이미 존재합니다.'
    } else {
      errorMessage.value = '스마트 필터 저장에 실패했습니다.'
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
    return { label: '전체 동기화', color: '#22c55e' }
  }
  if (total > 0 && synced > 0) {
    return { label: `일부 (${synced}/${total})`, color: '#eab308' }
  }
  return { label: '로컬 전용', color: '#ef4444' }
}

function handleGroupNewSeries(): void {
  actionNotice.value = `선택한 ${selectedIds.value.length}권을 새 시리즈로 묶기 기능은 Phase 5 수동 병합 API와 연동됩니다.`
}

function handleMergeIntoSeries(): void {
  actionNotice.value = `선택한 ${selectedIds.value.length}권을 기존 시리즈에 병합 기능은 Phase 5 수동 병합 API와 연동됩니다.`
}

function splitTags(value: string): string[] {
  return value.split(',').map(tag => tag.trim()).filter(Boolean)
}

function openBulkEdit(): void {
  bulkEditTargets.value = [...selectedIds.value]
  bulkAuthorEnabled.value = false
  bulkAuthor.value = ''
  bulkPublicationStatus.value = ''
  bulkAddTags.value = ''
  bulkRemoveTags.value = ''
  bulkEditError.value = null
  void nextTick(() => document.getElementById('bulk-series-author-toggle')?.focus())
}

function closeBulkEdit(): void {
  if (!savingBulkEdit.value) bulkEditTargets.value = []
}

async function saveBulkEdit(): Promise<void> {
  if (!canSaveBulkEdit.value || savingBulkEdit.value || bulkEditTargets.value.length === 0) return
  savingBulkEdit.value = true
  bulkEditError.value = null
  try {
    const updatedCount = await updateSeriesInBulk({
      seriesIds: bulkEditTargets.value,
      author: bulkAuthorEnabled.value ? bulkAuthor.value.trim() : undefined,
      publicationStatus: bulkPublicationStatus.value || undefined,
      addTags: splitTags(bulkAddTags.value),
      removeTags: splitTags(bulkRemoveTags.value),
    })
    bulkEditTargets.value = []
    clearSelection()
    await loadSeries()
    actionNotice.value = `${updatedCount}개 작품의 정보를 수정했습니다.`
  } catch (error) {
    bulkEditError.value = isAxiosError(error) && error.response?.status === 404
      ? '선택한 작품 중 삭제된 작품이 있습니다. 목록을 새로 불러와 다시 선택해 주세요.'
      : '작품 정보를 저장하지 못했습니다.'
  } finally {
    savingBulkEdit.value = false
  }
}

function openSeries(series: Series): void {
  void router.push(`/series/${series.id}`)
}

function onLibrarySelect(event: Event): void {
  const val = (event.target as HTMLSelectElement).value
  libraryStore.setActiveLibrary(val === 'all' ? null : Number(val))
}

function onSortSelect(event: Event): void {
  libraryStore.sortBy = (event.target as HTMLSelectElement).value as LibrarySortKey
}

async function loadSeries(): Promise<void> {
  errorMessage.value = null
  try {
    await libraryStore.fetchSeries()
  } catch {
    errorMessage.value = '서재 목록을 불러오지 못했습니다.'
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
  () => libraryStore.searchQuery,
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
    <!-- Top Toolbar & Filters -->
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div class="flex items-center gap-2">
        <h1 class="text-[var(--text-base)] font-semibold">{{ pageTitle }}</h1>
        <span
          v-if="libraryStore.activeLibrary"
          class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--text-2xs)] text-[var(--muted-foreground)]"
        >
          {{ libraryStore.activeLibrary.groupingMode === 'MANUAL_FLAT' ? '수동 묶기' : '자동 시리즈' }}
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-2 text-[var(--text-xs)]">
        <select
          :value="selectedSmartFilterId ?? ''"
          aria-label="스마트 필터 선택"
          class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)]"
          @change="onSmartFilterSelect"
        >
          <option value="">스마트 필터 선택...</option>
          <option v-for="sf in libraryStore.smartFilters" :key="sf.id" :value="sf.id">
            {{ sf.name }}
          </option>
        </select>

        <select
          :value="libraryStore.activeLibraryId ?? 'all'"
          aria-label="라이브러리 필터"
          class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)]"
          @change="onLibrarySelect"
        >
          <option value="all">전체 라이브러리</option>
          <option v-for="lib in libraryStore.libraries" :key="lib.id" :value="lib.id">
            {{ lib.name }}
          </option>
        </select>

        <select
          :value="libraryStore.sortBy"
          aria-label="정렬 기준"
          class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)]"
          @change="onSortSelect"
        >
          <option value="recent">최근 업데이트순</option>
          <option value="title">제목순</option>
          <option value="progress">진행률순</option>
        </select>

        <label
          class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] inline-flex items-center gap-1.5 cursor-pointer select-none"
        >
          <input
            v-model="libraryStore.cacheOnly"
            type="checkbox"
            class="accent-[var(--primary)]"
          />
          <span>로컬 캐시됨만</span>
        </label>

        <button
          v-if="authStore.isAdmin || isManualFlatLibrary"
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors"
          :class="
            selectMode
              ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)]'
              : 'bg-[var(--card)] border-[var(--border)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
          "
          :title="selectMode ? '선택 모드 종료' : '선택 모드'"
          :aria-label="selectMode ? '선택 모드 종료' : '선택 모드'"
          @click="
            () => {
              selectMode = !selectMode
              if (!selectMode) selectedIds = []
            }
          "
        >
          <AppIcon name="select" :size="15" />
        </button>

        <button
          type="button"
          class="h-8 px-2.5 rounded-[var(--radius-sm)] border inline-flex items-center gap-1.5 transition-colors"
          :class="
            filterPanelOpen || activeFilterCount > 0
              ? 'bg-[var(--primary-subtle)] border-[var(--primary-border)] text-[var(--link)] font-medium'
              : 'bg-[var(--card)] border-[var(--border)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
          "
          title="필터"
          aria-label="필터"
          :aria-expanded="filterPanelOpen"
          @click="filterPanelOpen = !filterPanelOpen"
        >
          <AppIcon name="filter" :size="14" />
          <span
            v-if="activeFilterCount > 0"
            class="px-1.5 py-0.2 rounded-full bg-[var(--primary)] text-[var(--primary-foreground)] text-[var(--text-2xs)] tabular-nums leading-tight"
          >
            {{ activeFilterCount }}
          </span>
        </button>

        <!-- View Mode Toggle -->
        <div class="inline-flex h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] overflow-hidden" role="group" aria-label="보기 방식">
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center transition-colors"
            :class="viewMode === 'grid' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="그리드 보기"
            aria-label="그리드 보기"
            @click="setViewMode('grid')"
          >
            <AppIcon name="grid" :size="15" />
          </button>
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="viewMode === 'list' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="리스트 보기"
            aria-label="리스트 보기"
            @click="setViewMode('list')"
          >
            <AppIcon name="list" :size="15" />
          </button>
        </div>

        <!-- Density Toggle (Grid Only) -->
        <div
          v-if="viewMode === 'grid'"
          class="hidden sm:inline-flex h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] overflow-hidden"
          role="group"
          aria-label="그리드 밀도"
        >
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center transition-colors"
            :class="gridDensity === 'normal' ? 'bg-[var(--elevated)] text-[var(--foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="보통 밀도"
            aria-label="보통 밀도"
            @click="setGridDensity('normal')"
          >
            <AppIcon name="density-normal" :size="14" />
          </button>
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="gridDensity === 'compact' ? 'bg-[var(--elevated)] text-[var(--foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="조밀한 밀도"
            aria-label="조밀한 밀도"
            @click="setGridDensity('compact')"
          >
            <AppIcon name="density-compact" :size="14" />
          </button>
        </div>

        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
          title="필터 초기화"
          aria-label="필터 초기화"
          @click="resetAllFilters"
        >
          <AppIcon name="reset" :size="14" />
        </button>
      </div>
    </div>

    <!-- Mobile Search Input -->
    <div class="sm:hidden">
      <input
        type="search"
        :value="libraryStore.searchQuery"
        placeholder="작품명, 작가, 태그 검색..."
        class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--text-xs)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        @input="(e) => libraryStore.setSearchQuery((e.target as HTMLInputElement).value)"
      />
    </div>

    <!-- Library Quick Tabs -->
    <div v-if="libraryStore.libraries.length > 0" class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
      <button
        type="button"
        class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-medium shrink-0 transition-colors"
        :class="
          libraryStore.activeLibraryId === null
            ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="libraryStore.setActiveLibrary(null)"
      >
        전체
      </button>
      <button
        v-for="lib in libraryStore.libraries"
        :key="lib.id"
        type="button"
        class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-medium shrink-0 transition-colors"
        :class="
          libraryStore.activeLibraryId === lib.id
            ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="libraryStore.setActiveLibrary(lib.id)"
      >
        {{ lib.name }}
      </button>
    </div>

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
        title="닫기"
        aria-label="닫기"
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

    <!-- Collapsible Multi-Filter Panel (Kavita Style) -->
    <div
      v-if="filterPanelOpen"
      class="p-3.5 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3 text-[var(--text-xs)]"
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex flex-wrap items-center gap-1.5">
          <span class="text-[var(--muted-foreground)] font-medium mr-1">독서 상태</span>
          <button
            v-for="opt in READ_STATUS_OPTIONS"
            :key="opt.value"
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
            :class="
              libraryStore.readStatus === opt.value
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="setReadStatus(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>

        <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
          표시: {{ displayedSeries.length }} / {{ libraryStore.filteredSeries.length }}작품
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-4 pt-2 border-t border-[var(--card-border)]">
        <div class="flex flex-wrap items-center gap-1.5">
          <span class="text-[var(--muted-foreground)] font-medium mr-1">연재 상태</span>
          <button
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
            :class="
              selectedStatuses.length === 0
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="clearStatuses"
          >
            전체
          </button>
          <button
            v-for="opt in PUBLICATION_STATUS_OPTIONS"
            :key="opt.value"
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
            :class="
              selectedStatuses.includes(opt.value)
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="toggleStatus(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>

        <div class="flex flex-wrap items-center gap-1.5">
          <span class="text-[var(--muted-foreground)] font-medium mr-1">연령 등급</span>
          <button
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
            :class="
              selectedAgeRatings.length === 0
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="clearAgeRatings"
          >
            전체
          </button>
          <button
            v-for="opt in AGE_RATING_OPTIONS"
            :key="opt.value"
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
            :class="
              selectedAgeRatings.includes(opt.value)
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="toggleAgeRating(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div
        v-if="availableTags.length > 0"
        class="flex flex-wrap items-center gap-1.5 pt-2 border-t border-[var(--card-border)]"
      >
        <span class="text-[var(--muted-foreground)] font-medium mr-1">태그</span>
        <button
          v-for="tag in availableTags"
          :key="tag"
          type="button"
          class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] transition-colors"
          :class="
            selectedTags.includes(tag)
              ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
              : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
          "
          @click="toggleTag(tag)"
        >
          #{{ tag }}
        </button>
      </div>

      <!-- Save as Smart Filter Inline Form -->
      <form
        class="flex flex-wrap items-center gap-2 pt-2.5 border-t border-[var(--card-border)]"
        @submit.prevent="handleSaveSmartFilter"
      >
        <input
          v-model="newSmartFilterName"
          type="text"
          placeholder="새 스마트 필터 이름..."
          class="flex-1 min-w-[180px] max-w-xs h-7 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        />
        <label class="inline-flex items-center gap-1.5 text-[var(--muted-foreground)] cursor-pointer select-none">
          <input
            v-model="newSmartFilterPinned"
            type="checkbox"
            class="accent-[var(--primary)]"
          />
          <span>대시보드 선반에 고정</span>
        </label>
        <button
          type="submit"
          :disabled="savingSmartFilter || !newSmartFilterName.trim()"
          class="h-7 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-40 disabled:cursor-not-allowed"
        >
          {{ savingSmartFilter ? '저장 중...' : '필터 저장' }}
        </button>
      </form>
    </div>

    <!-- Series Grid View -->
    <div v-if="displayedSeries.length > 0" class="flex items-start gap-2 sm:gap-3">
      <div
        v-if="viewMode === 'grid'"
        class="grid min-w-0 flex-1"
        :class="gridClass"
      >
        <SeriesCard
          v-for="series in displayedSeries"
          :key="series.id"
          :id="`library-series-${series.id}`"
          class="scroll-mt-[calc(var(--header-height)+1rem)]"
          :variant="gridDensity === 'compact' ? 'compact' : 'default'"
          :series="series"
          :cover-url="getCoverImageUrl(series.coverPath, series.updatedAt)"
          :subtitle="series.author || ''"
          :selectable="selectMode"
          :selected="selectedIds.includes(series.id)"
          :is-loose-volume="isManualFlatLibrary"
          action-label="상세 보기 →"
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
        aria-label="서재 작품 목록 테이블"
        class="min-w-0 flex-1 overflow-x-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--focus-ring)]"
      >
        <table class="w-full text-left border-collapse text-[var(--text-xs)]">
          <thead class="sticky top-0 z-10 bg-[var(--sidebar)] border-b border-[var(--border)] text-[var(--muted-foreground)]">
            <tr>
              <th v-if="selectMode" class="w-10 px-3 py-2.5 text-center">선택</th>
              <th class="w-14 px-3 py-2.5">표지</th>
              <th class="px-3 py-2.5">작품명 / 작가</th>
              <th class="px-3 py-2.5 whitespace-nowrap">연재 · 등급</th>
              <th class="px-3 py-2.5 whitespace-nowrap text-right">분량</th>
              <th class="px-3 py-2.5 whitespace-nowrap">동기화</th>
              <th class="px-3 py-2.5 whitespace-nowrap text-right">업데이트</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-[var(--card-border)]">
            <tr
              v-for="series in displayedSeries"
              :key="series.id"
              :id="`library-series-${series.id}`"
              class="cursor-pointer scroll-mt-[calc(var(--header-height)+1rem)] transition-colors"
              :class="
                selectMode && selectedIds.includes(series.id)
                  ? 'bg-[var(--primary-subtle)]'
                  : 'hover:bg-[var(--card-hover)]'
              "
              @click="selectMode ? toggleSelection(series.id) : openSeries(series)"
            >
              <td v-if="selectMode" class="px-3 py-2 text-center" @click.stop>
                <input
                  type="checkbox"
                  :checked="selectedIds.includes(series.id)"
                  :aria-label="`${series.title} 선택`"
                  class="accent-[var(--primary)]"
                  @change="toggleSelection(series.id)"
                />
              </td>
              <td class="px-3 py-2">
                <div class="w-9 h-[54px] rounded-[var(--radius-sm)] overflow-hidden bg-[var(--bg-subtle)] border border-[var(--card-border)]">
                  <img
                    v-if="getCoverImageUrl(series.coverPath, series.updatedAt)"
                    :src="getCoverImageUrl(series.coverPath, series.updatedAt)!"
                    :alt="series.title"
                    loading="lazy"
                    class="w-full h-full object-cover"
                  />
                </div>
              </td>
              <td class="px-3 py-2 min-w-[180px]">
                <div class="font-semibold text-[var(--foreground)] line-clamp-1">{{ series.title }}</div>
                <div class="text-[var(--text-2xs)] text-[var(--muted-foreground)] line-clamp-1 mt-0.5">
                  {{ series.author || '작가 미상' }}
                </div>
              </td>
              <td class="px-3 py-2 whitespace-nowrap text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                {{ series.publicationStatus }} · {{ series.ageRating }}
              </td>
              <td class="px-3 py-2 whitespace-nowrap text-right tabular-nums text-[var(--muted-foreground)]">
                <span v-if="series.totalChapters !== undefined">{{ series.totalChapters }}권 · </span>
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
        aria-label="제목 색인"
        class="no-scrollbar sticky top-[calc(var(--header-height)+1rem)] flex max-h-[calc(100dvh-var(--header-height)-2rem)] shrink-0 flex-col overflow-y-auto overscroll-contain"
      >
        <button
          v-for="{ label, targetId } in titleIndex"
          :key="label"
          type="button"
          :aria-label="label === '#' ? '숫자 및 기타 제목으로 이동' : `${label} 제목으로 이동`"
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
      조건에 맞는 작품이 없습니다.
    </div>

    <!-- Selection actions -->
    <div
      v-if="selectMode && selectedIds.length > 0"
      class="fixed bottom-5 left-1/2 -translate-x-1/2 z-[var(--z-action-bar)] w-[calc(100%-32px)] max-w-[680px] rounded-[var(--radius-xl)] bg-[var(--elevated)] border border-[var(--border-strong)] shadow-[var(--shadow-modal)] px-3.5 py-2.5 flex flex-wrap items-center justify-between gap-2 text-[var(--text-xs)]"
    >
      <div class="flex items-center gap-2">
        <span
          class="px-2 py-1 rounded-[var(--radius-sm)] font-semibold tabular-nums"
          style="background-color: var(--primary-subtle); color: var(--link)"
        >
          {{ selectedIds.length }}개 선택됨
        </span>
        <button
          v-if="authStore.isAdmin"
          type="button"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
          @click="openBulkEdit"
        >
          정보 일괄 편집
        </button>
        <button
          v-if="isManualFlatLibrary"
          type="button"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
          @click="handleGroupNewSeries"
        >
          새 시리즈로 묶기
        </button>
        <button
          v-if="isManualFlatLibrary"
          type="button"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)]"
          @click="handleMergeIntoSeries"
        >
          기존 시리즈에 병합
        </button>
      </div>
      <button
        type="button"
        class="w-7 h-7 rounded-[var(--radius-sm)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center"
        title="선택 해제"
        aria-label="선택 해제"
        @click="clearSelection"
      >
        <AppIcon name="close" :size="14" />
      </button>
    </div>

    <div
      v-if="bulkEditTargets.length > 0"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-black/60 p-4"
      @click.self="closeBulkEdit"
      @keydown.esc.stop="closeBulkEdit"
    >
      <form
        role="dialog"
        aria-modal="true"
        aria-labelledby="bulk-series-title"
        class="w-full max-w-md max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] p-5 text-[var(--text-xs)] shadow-[var(--shadow-modal)] space-y-4"
        @submit.prevent="saveBulkEdit"
      >
        <h2 id="bulk-series-title" class="text-[var(--text-sm)] font-semibold">{{ bulkEditTargets.length }}개 작품 정보 편집</h2>
        <div class="space-y-1.5">
          <label class="flex items-center gap-2">
            <input id="bulk-series-author-toggle" v-model="bulkAuthorEnabled" type="checkbox" />
            작가 변경
          </label>
          <input
            v-model="bulkAuthor"
            aria-label="작가 이름"
            :disabled="!bulkAuthorEnabled"
            placeholder="비워 두면 기존 작가를 지웁니다"
            class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5 disabled:opacity-50"
          />
        </div>
        <label class="block space-y-1.5">
          <span>연재 상태</span>
          <select v-model="bulkPublicationStatus" class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5">
            <option value="">변경 안 함</option>
            <option v-for="option in PUBLICATION_STATUS_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </label>
        <label class="block space-y-1.5">
          <span>추가할 태그</span>
          <input v-model="bulkAddTags" placeholder="쉼표로 구분" class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5" />
        </label>
        <label class="block space-y-1.5">
          <span>제거할 태그</span>
          <input v-model="bulkRemoveTags" placeholder="쉼표로 구분" class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5" />
        </label>
        <p v-if="bulkEditError" role="alert" class="text-[var(--danger)]">{{ bulkEditError }}</p>
        <div class="flex justify-end gap-2 border-t border-[var(--border)] pt-3">
          <button type="button" :disabled="savingBulkEdit" class="rounded-[var(--radius-sm)] border border-[var(--border)] px-3 py-1.5" @click="closeBulkEdit">취소</button>
          <button type="submit" :disabled="!canSaveBulkEdit || savingBulkEdit" class="rounded-[var(--radius-sm)] bg-[var(--primary)] px-3 py-1.5 font-semibold text-[var(--primary-foreground)] disabled:opacity-50">
            {{ savingBulkEdit ? '저장 중…' : '저장' }}
          </button>
        </div>
      </form>
    </div>
  </section>
</template>
