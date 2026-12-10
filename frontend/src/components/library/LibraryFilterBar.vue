<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import type { LibrarySortKey } from '@/stores/library'
import { AGE_RATING_OPTIONS, PUBLICATION_STATUS_OPTIONS } from '@/utils/formatters'
import type {
  AgeRating,
  Library,
  LibraryViewMode,
  PublicationStatus,
  ReadStatusFilter,
  SmartFilterItem,
} from '@/types/models'

const READ_STATUS_OPTIONS: Array<{ value: ReadStatusFilter; label: string }> = [
  { value: 'ALL', label: '전체' },
  { value: 'UNREAD', label: '안 읽음' },
  { value: 'READING', label: '읽는 중' },
  { value: 'COMPLETED', label: '완독' },
]

defineProps<{
  pageTitle: string
  activeLibrary: Library | null
  activeLibraryId: number | null
  libraries: Library[]
  smartFilters: SmartFilterItem[]
  selectedSmartFilterId: number | null
  sortBy: LibrarySortKey
  cacheOnly: boolean
  searchQuery: string
  isAdmin: boolean
  selectMode: boolean
  filterPanelOpen: boolean
  activeFilterCount: number
  viewMode: LibraryViewMode
  gridDensity: 'normal' | 'compact'
  readStatus: ReadStatusFilter
  selectedStatuses: PublicationStatus[]
  selectedAgeRatings: AgeRating[]
  selectedTags: string[]
  availableTags: string[]
  displayedCount: number
  filteredCount: number
  newSmartFilterName: string
  newSmartFilterPinned: boolean
  savingSmartFilter: boolean
}>()

const emit = defineEmits<{
  'select-smart-filter': [id: number | null]
  'select-library': [id: number | null]
  'update-sort': [sort: LibrarySortKey]
  'update-cache-only': [value: boolean]
  'update-search-query': [query: string]
  'toggle-select-mode': []
  'toggle-filter-panel': []
  'set-view-mode': [mode: LibraryViewMode]
  'set-grid-density': [density: 'normal' | 'compact']
  'reset-all-filters': []
  'set-read-status': [status: ReadStatusFilter]
  'clear-statuses': []
  'toggle-status': [status: PublicationStatus]
  'clear-age-ratings': []
  'toggle-age-rating': [rating: AgeRating]
  'toggle-tag': [tag: string]
  'update:newSmartFilterName': [value: string]
  'update:newSmartFilterPinned': [value: boolean]
  'save-smart-filter': []
}>()

function onSmartFilterSelect(event: Event): void {
  const val = (event.target as HTMLSelectElement).value
  emit('select-smart-filter', val ? Number(val) : null)
}

function onLibrarySelect(event: Event): void {
  const val = (event.target as HTMLSelectElement).value
  emit('select-library', val === 'all' ? null : Number(val))
}

function onSortSelect(event: Event): void {
  emit('update-sort', (event.target as HTMLSelectElement).value as LibrarySortKey)
}
</script>

<template>
  <div class="space-y-5">
    <!-- Top Toolbar & Filters -->
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div class="flex items-center gap-2">
        <h1 class="text-[var(--text-base)] font-semibold">{{ pageTitle }}</h1>
        <span
          v-if="activeLibrary"
          class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--text-2xs)] text-[var(--muted-foreground)]"
        >
          {{ activeLibrary.groupingMode === 'MANUAL_FLAT' ? '수동 묶기' : '자동 시리즈' }}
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
          <option v-for="sf in smartFilters" :key="sf.id" :value="sf.id">
            {{ sf.name }}
          </option>
        </select>

        <select
          :value="activeLibraryId ?? 'all'"
          aria-label="라이브러리 필터"
          class="h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--foreground)]"
          @change="onLibrarySelect"
        >
          <option value="all">전체 라이브러리</option>
          <option v-for="lib in libraries" :key="lib.id" :value="lib.id">
            {{ lib.name }}
          </option>
        </select>

        <select
          :value="sortBy"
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
            :checked="cacheOnly"
            type="checkbox"
            class="accent-[var(--primary)]"
            @change="(e) => emit('update-cache-only', (e.target as HTMLInputElement).checked)"
          />
          <span>로컬 캐시됨만</span>
        </label>

        <button
          v-if="isAdmin"
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border inline-flex items-center justify-center transition-colors"
          :class="
            selectMode
              ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)]'
              : 'bg-[var(--card)] border-[var(--border)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
          "
          :title="selectMode ? '선택 모드 종료' : '선택 모드'"
          :aria-label="selectMode ? '선택 모드 종료' : '선택 모드'"
          @click="emit('toggle-select-mode')"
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
          @click="emit('toggle-filter-panel')"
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
            @click="emit('set-view-mode', 'grid')"
          >
            <AppIcon name="grid" :size="15" />
          </button>
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="viewMode === 'list' ? 'bg-[var(--primary)] text-[var(--primary-foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="리스트 보기"
            aria-label="리스트 보기"
            @click="emit('set-view-mode', 'list')"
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
            @click="emit('set-grid-density', 'normal')"
          >
            <AppIcon name="density-normal" :size="14" />
          </button>
          <button
            type="button"
            class="w-8 inline-flex items-center justify-center border-l border-[var(--border)] transition-colors"
            :class="gridDensity === 'compact' ? 'bg-[var(--elevated)] text-[var(--foreground)]' : 'text-[var(--muted-foreground)] hover:text-[var(--foreground)]'"
            title="조밀한 밀도"
            aria-label="조밀한 밀도"
            @click="emit('set-grid-density', 'compact')"
          >
            <AppIcon name="density-compact" :size="14" />
          </button>
        </div>

        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
          title="필터 초기화"
          aria-label="필터 초기화"
          @click="emit('reset-all-filters')"
        >
          <AppIcon name="reset" :size="14" />
        </button>
      </div>
    </div>

    <!-- Mobile Search Input -->
    <div class="sm:hidden">
      <input
        type="search"
        :value="searchQuery"
        aria-label="작품명, 작가, 태그 검색"
        placeholder="작품명, 작가, 태그 검색..."
        class="w-full h-9 px-3 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--text-xs)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
        @input="(e) => emit('update-search-query', (e.target as HTMLInputElement).value)"
      />
    </div>

    <!-- Library Quick Tabs -->
    <div v-if="libraries.length > 0" class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
      <button
        type="button"
        class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-medium shrink-0 transition-colors"
        :class="
          activeLibraryId === null
            ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="emit('select-library', null)"
      >
        전체
      </button>
      <button
        v-for="lib in libraries"
        :key="lib.id"
        type="button"
        class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-medium shrink-0 transition-colors"
        :class="
          activeLibraryId === lib.id
            ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="emit('select-library', lib.id)"
      >
        {{ lib.name }}
      </button>
    </div>

    <slot name="notices" />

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
              readStatus === opt.value
                ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                : 'bg-[var(--background)] border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
            "
            @click="emit('set-read-status', opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>

        <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums">
          표시: {{ displayedCount }} / {{ filteredCount }}작품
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
            @click="emit('clear-statuses')"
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
            @click="emit('toggle-status', opt.value)"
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
            @click="emit('clear-age-ratings')"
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
            @click="emit('toggle-age-rating', opt.value)"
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
          @click="emit('toggle-tag', tag)"
        >
          #{{ tag }}
        </button>
      </div>

      <!-- Save as Smart Filter Inline Form -->
      <form
        class="flex flex-wrap items-center gap-2 pt-2.5 border-t border-[var(--card-border)]"
        @submit.prevent="emit('save-smart-filter')"
      >
        <input
          :value="newSmartFilterName"
          type="text"
          placeholder="새 스마트 필터 이름..."
          class="flex-1 min-w-[180px] max-w-xs h-7 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] text-[var(--foreground)] placeholder-[var(--placeholder)]"
          @input="(e) => emit('update:newSmartFilterName', (e.target as HTMLInputElement).value)"
        />
        <label class="inline-flex items-center gap-1.5 text-[var(--muted-foreground)] cursor-pointer select-none">
          <input
            :checked="newSmartFilterPinned"
            type="checkbox"
            class="accent-[var(--primary)]"
            @change="(e) => emit('update:newSmartFilterPinned', (e.target as HTMLInputElement).checked)"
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
  </div>
</template>
