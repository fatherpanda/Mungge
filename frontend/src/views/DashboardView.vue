<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import SeriesCard from '@/components/SeriesCard.vue'
import ShelfCarousel from '@/components/ShelfCarousel.vue'
import AppIcon from '@/components/AppIcon.vue'
import { getCoverImageUrl } from '@/api/library'
import { useAuthStore } from '@/stores/auth'
import { useLibraryStore } from '@/stores/library'
import type { DashboardItem, Series } from '@/types/models'

const router = useRouter()
const authStore = useAuthStore()
const libraryStore = useLibraryStore()
const errorMessage = ref<string | null>(null)
const hasLoaded = ref(false)

const onDeck = computed(() => libraryStore.dashboard.onDeck)
const recentlyAdded = computed(() => libraryStore.dashboard.recentlyAdded)
const recentlyUpdated = computed(() => libraryStore.dashboard.recentlyUpdated)
const customShelves = computed(() => libraryStore.dashboard.customShelves ?? [])

const isEmptyLibrary = computed(
  () =>
    hasLoaded.value &&
    !libraryStore.dashboardLoading &&
    onDeck.value.length === 0 &&
    recentlyAdded.value.length === 0 &&
    recentlyUpdated.value.length === 0 &&
    customShelves.value.length === 0,
)

function getProgressPercent(item: DashboardItem): number {
  const total = item.chapter.totalPages || item.progress?.totalPages || 0
  if (total <= 0) return 0
  const current = item.progress?.currentPage ?? 0
  return Math.min(100, Math.round((current / total) * 100))
}

function getProgressText(item: DashboardItem): string {
  const total = item.chapter.totalPages || item.progress?.totalPages || 0
  const current = item.progress?.currentPage ?? 0
  return `${current}/${total}p`
}

function openChapterReader(item: DashboardItem): void {
  void router.push(`/reader/${item.chapter.id}`)
}

function openSeriesDetail(series: Series): void {
  void router.push(`/series/${series.id}`)
}

async function loadDashboard(): Promise<void> {
  errorMessage.value = null
  try {
    await libraryStore.fetchDashboard()
  } catch {
    errorMessage.value = t('dashboard.couldNotLoadTheDashboard')
  } finally {
    hasLoaded.value = true
  }
}

onMounted(() => {
  void loadDashboard()
})
</script>

<template>
  <section class="space-y-7">
    <!-- Page Header -->
    <div class="flex flex-wrap items-center justify-between gap-3">
      <h1 class="text-[var(--text-base)] font-semibold">{{ t('navigation.dashboard') }}</h1>
      <div class="flex items-center gap-2 text-[var(--text-xs)]">
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
          :title="t('common.refresh')"
          :aria-label="t('common.refresh')"
          @click="loadDashboard"
        >
          <AppIcon name="refresh" :size="15" />
        </button>
        <RouterLink
          to="/library"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
        >
          {{ t('navigation.allTitles') }}
        </RouterLink>
      </div>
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

    <!-- Empty Onboarding -->
    <div
      v-if="isEmptyLibrary"
      class="p-8 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] text-center space-y-3"
    >
      <h2 class="text-[var(--text-sm)] font-semibold">{{ t('dashboard.empty') }}</h2>
      <div v-if="authStore.isAdmin" class="flex items-center justify-center gap-2 pt-1 text-[var(--text-xs)]">
        <RouterLink
          to="/settings?tab=libraries"
          class="px-3.5 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium"
        >
          {{ t('dashboard.addALibrary') }}
        </RouterLink>
        <RouterLink
          to="/settings?tab=cloud"
          class="px-3.5 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)]"
        >
          {{ t('dashboard.connectGoogleDrive') }}
        </RouterLink>
      </div>
    </div>

    <!-- On Deck (Continue Reading) -->
    <ShelfCarousel
      v-if="onDeck.length > 0"
      :title="t('dashboard.continueReading')"
      :count="onDeck.length"
      :item-count="onDeck.length"
      view-all-to="/library"
    >
      <SeriesCard
        v-for="item in onDeck"
        :key="item.chapter.id"
        class="w-[148px] sm:w-[164px] lg:w-[180px] shrink-0 snap-start"
        :series="item.series"
        :cover-url="
          getCoverImageUrl(item.chapter.coverPath || item.series.coverPath, item.chapter.updatedAt)
        "
        :subtitle="item.chapter.title"
        :progress-percent="getProgressPercent(item)"
        :progress-text="getProgressText(item)"
        :is-cached="item.chapter.isCached"
        :storage-type="item.chapter.storageType"
        :setting-summary="item.settingSummary || ''"
        :action-label="t('seriesCard.continueReading')"
        @open="openChapterReader(item)"
        @open-detail="openSeriesDetail(item.series)"
      />
    </ShelfCarousel>

    <!-- Recently Added -->
    <ShelfCarousel
      v-if="recentlyAdded.length > 0"
      :title="t('dashboard.recentlyAdded')"
      :count="recentlyAdded.length"
      :item-count="recentlyAdded.length"
      view-all-to="/library"
    >
      <SeriesCard
        v-for="series in recentlyAdded"
        :key="series.id"
        class="w-[148px] sm:w-[164px] lg:w-[180px] shrink-0 snap-start"
        variant="compact"
        :series="series"
        :cover-url="getCoverImageUrl(series.coverPath, series.updatedAt)"
        @open="openSeriesDetail(series)"
        @open-detail="openSeriesDetail(series)"
      />
    </ShelfCarousel>

    <!-- Recently Updated -->
    <ShelfCarousel
      v-if="recentlyUpdated.length > 0"
      :title="t('dashboard.recentlyUpdated')"
      :count="recentlyUpdated.length"
      :item-count="recentlyUpdated.length"
      view-all-to="/library"
    >
      <SeriesCard
        v-for="series in recentlyUpdated"
        :key="series.id"
        class="w-[148px] sm:w-[164px] lg:w-[180px] shrink-0 snap-start"
        variant="compact"
        :series="series"
        :cover-url="getCoverImageUrl(series.coverPath, series.updatedAt)"
        @open="openSeriesDetail(series)"
        @open-detail="openSeriesDetail(series)"
      />
    </ShelfCarousel>

    <!-- Custom Smart Filter Shelves -->
    <ShelfCarousel
      v-for="shelf in customShelves"
      :key="shelf.smartFilterId"
      :title="shelf.name"
      :count="shelf.totalCount"
      :item-count="shelf.items.length"
      :view-all-to="`/library?smartFilterId=${shelf.smartFilterId}`"
    >
      <SeriesCard
        v-for="series in shelf.items"
        :key="series.id"
        class="w-[148px] sm:w-[164px] lg:w-[180px] shrink-0 snap-start"
        variant="compact"
        :series="series"
        :cover-url="getCoverImageUrl(series.coverPath, series.updatedAt)"
        @open="openSeriesDetail(series)"
        @open-detail="openSeriesDetail(series)"
      />
    </ShelfCarousel>
  </section>
</template>
