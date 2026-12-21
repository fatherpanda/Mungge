import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as libraryApi from '@/api/library'
import { isRequestCanceled } from '@/utils/error'
import type {
  DashboardResponse,
  Library,
  LibraryUpsertPayload,
  ReadStatusFilter,
  Series,
  SmartFilterItem,
} from '@/types/models'

export type LibrarySortKey = 'recent' | 'title' | 'progress'

export const DEFAULT_SERIES_PAGE_SIZE = 100

const HANGUL_INITIALS = 'ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ'
const TITLE_INDEX_ORDER = `#${HANGUL_INITIALS}ABCDEFGHIJKLMNOPQRSTUVWXYZ`
const titleCollator = new Intl.Collator('ko')

export function getTitleIndexLabel(series: Series): string {
  const title = series.sortTitle.trim() || series.title.trim()
  const first = title.normalize('NFKD').charAt(0)
  const initial = HANGUL_INITIALS[first.charCodeAt(0) - 0x1100]
  const latin = first.toUpperCase()
  return initial ?? (/^[A-Z]$/.test(latin) ? latin : '#')
}

export const useLibraryStore = defineStore('library', () => {
  const dashboard = ref<DashboardResponse>({
    onDeck: [],
    recentlyAdded: [],
    recentlyUpdated: [],
  })
  const libraries = ref<Library[]>([])
  const seriesList = ref<Series[]>([])
  const seriesTotalCount = ref(0)
  const seriesPage = ref(0)
  const seriesPageSize = ref(DEFAULT_SERIES_PAGE_SIZE)
  const seriesHasMore = ref(false)
  const seriesLoadingMore = ref(false)
  const smartFilters = ref<SmartFilterItem[]>([])
  const activeLibraryId = ref<number | null>(null)
  const searchQuery = ref('')
  const creatorQuery = ref('')
  const cacheOnly = ref(false)
  const readStatus = ref<ReadStatusFilter>('ALL')
  const sortBy = ref<LibrarySortKey>('title')
  const dashboardLoading = ref(false)
  const librariesLoading = ref(false)
  const seriesLoading = ref(false)
  const loading = computed(
    () => dashboardLoading.value || librariesLoading.value || seriesLoading.value,
  )
  let resetEpoch = 0
  let dashboardAbortController: AbortController | null = null
  let librariesAbortController: AbortController | null = null
  let seriesAbortController: AbortController | null = null
  let smartFiltersAbortController: AbortController | null = null

  const activeLibrary = computed<Library | null>(() => {
    if (activeLibraryId.value === null) return null
    return libraries.value.find((lib) => lib.id === activeLibraryId.value) ?? null
  })

  const filteredSeries = computed(() => {
    const query = searchQuery.value.trim().toLowerCase()
    const filtered = seriesList.value.filter((item) => {
      if (activeLibraryId.value !== null && item.libraryId !== activeLibraryId.value) {
        return false
      }
      if (!query) return true
      const inTitle = item.title.toLowerCase().includes(query)
      const inAuthor = (item.author ?? '').toLowerCase().includes(query)
      const inTags = (item.tags ?? []).some((tag) => tag.toLowerCase().includes(query))
      return inTitle || inAuthor || inTags
    })

    if (sortBy.value === 'title') {
      return filtered
        .map((series) => ({ series, index: TITLE_INDEX_ORDER.indexOf(getTitleIndexLabel(series)) }))
        .sort((a, b) => a.index - b.index || titleCollator.compare(a.series.sortTitle, b.series.sortTitle))
        .map(({ series }) => series)
    }
    if (sortBy.value === 'progress') {
      return filtered
    }
    return [...filtered].sort(
      (a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime(),
    )
  })

  async function fetchDashboard(): Promise<DashboardResponse> {
    dashboardAbortController?.abort()
    const controller = new AbortController()
    const epoch = resetEpoch
    dashboardAbortController = controller
    dashboardLoading.value = true
    try {
      const data = await libraryApi.getDashboard({ signal: controller.signal })
      if (epoch !== resetEpoch || dashboardAbortController !== controller || controller.signal.aborted) {
        return dashboard.value
      }
      dashboard.value = data
      return data
    } catch (err) {
      if (epoch !== resetEpoch || isRequestCanceled(err) || controller.signal.aborted) {
        return dashboard.value
      }
      throw err
    } finally {
      if (dashboardAbortController === controller) {
        dashboardAbortController = null
        dashboardLoading.value = false
      }
    }
  }

  async function fetchLibraries(): Promise<Library[]> {
    librariesAbortController?.abort()
    const controller = new AbortController()
    const epoch = resetEpoch
    librariesAbortController = controller
    librariesLoading.value = true
    try {
      const data = await libraryApi.getLibraries({ signal: controller.signal })
      if (epoch !== resetEpoch || librariesAbortController !== controller || controller.signal.aborted) {
        return libraries.value
      }
      libraries.value = data
      return data
    } catch (err) {
      if (epoch !== resetEpoch || isRequestCanceled(err) || controller.signal.aborted) {
        return libraries.value
      }
      throw err
    } finally {
      if (librariesAbortController === controller) {
        librariesAbortController = null
        librariesLoading.value = false
      }
    }
  }

  function buildSeriesQueryParams(page: number): libraryApi.SeriesQueryParams {
    return {
      libraryId: activeLibraryId.value ?? undefined,
      query: searchQuery.value.trim() || undefined,
      ...(creatorQuery.value.trim() ? { creator: creatorQuery.value.trim() } : {}),
      cacheOnly: cacheOnly.value || undefined,
      readStatus: readStatus.value !== 'ALL' ? readStatus.value : undefined,
      sort: sortBy.value,
      page,
      size: seriesPageSize.value,
    }
  }

  async function fetchSeries(): Promise<Series[]> {
    seriesAbortController?.abort()
    const controller = new AbortController()
    const epoch = resetEpoch
    seriesAbortController = controller
    seriesLoading.value = true
    seriesLoadingMore.value = false
    try {
      const result = await libraryApi.getSeriesPage(
        buildSeriesQueryParams(0),
        { signal: controller.signal },
      )
      if (epoch !== resetEpoch || seriesAbortController !== controller || controller.signal.aborted) {
        return seriesList.value
      }
      seriesList.value = result.items
      seriesTotalCount.value = result.totalCount
      seriesPage.value = result.page
      seriesHasMore.value = result.hasMore
      return result.items
    } catch (err) {
      if (epoch !== resetEpoch || isRequestCanceled(err) || controller.signal.aborted) {
        return seriesList.value
      }
      throw err
    } finally {
      if (seriesAbortController === controller) {
        seriesAbortController = null
        seriesLoading.value = false
      }
    }
  }

  async function fetchMoreSeries(): Promise<Series[]> {
    if (seriesLoading.value || seriesLoadingMore.value || !seriesHasMore.value) {
      return seriesList.value
    }
    const nextPage = seriesPage.value + 1
    const controller = new AbortController()
    const epoch = resetEpoch
    seriesAbortController = controller
    seriesLoadingMore.value = true
    try {
      const result = await libraryApi.getSeriesPage(
        buildSeriesQueryParams(nextPage),
        { signal: controller.signal },
      )
      if (epoch !== resetEpoch || seriesAbortController !== controller || controller.signal.aborted) {
        return seriesList.value
      }
      const existingIds = new Set(seriesList.value.map((item) => item.id))
      const appended = result.items.filter((item) => !existingIds.has(item.id))
      seriesList.value = [...seriesList.value, ...appended]
      seriesTotalCount.value = result.totalCount
      seriesPage.value = result.page
      seriesHasMore.value = result.hasMore
      return seriesList.value
    } catch (err) {
      if (epoch !== resetEpoch || isRequestCanceled(err) || controller.signal.aborted) {
        return seriesList.value
      }
      throw err
    } finally {
      if (seriesAbortController === controller) {
        seriesAbortController = null
        seriesLoadingMore.value = false
      }
    }
  }

  async function fetchSmartFilters(): Promise<SmartFilterItem[]> {
    smartFiltersAbortController?.abort()
    const controller = new AbortController()
    const epoch = resetEpoch
    smartFiltersAbortController = controller
    try {
      const data = await libraryApi.getSmartFilters({ signal: controller.signal })
      if (epoch !== resetEpoch || smartFiltersAbortController !== controller || controller.signal.aborted) {
        return smartFilters.value
      }
      smartFilters.value = data
      return data
    } catch (err) {
      if (epoch !== resetEpoch || isRequestCanceled(err) || controller.signal.aborted) {
        return smartFilters.value
      }
      throw err
    } finally {
      if (smartFiltersAbortController === controller) {
        smartFiltersAbortController = null
      }
    }
  }

  async function createLibrary(payload: LibraryUpsertPayload): Promise<Library> {
    const created = await libraryApi.createLibrary(payload)
    libraries.value = [...libraries.value, created]
    return created
  }

  async function updateLibrary(id: number, payload: LibraryUpsertPayload): Promise<Library> {
    const updated = await libraryApi.updateLibrary(id, payload)
    libraries.value = libraries.value.map((lib) => (lib.id === id ? updated : lib))
    return updated
  }

  async function removeLibrary(id: number, deleteRemote = false): Promise<void> {
    await libraryApi.deleteLibrary(id, deleteRemote)
    libraries.value = libraries.value.filter((lib) => lib.id !== id)
    if (activeLibraryId.value === id) {
      activeLibraryId.value = null
    }
  }

  function setActiveLibrary(libraryId: number | null): void {
    activeLibraryId.value = libraryId
  }

  function setSearchQuery(query: string): void {
    searchQuery.value = query
  }

  function resetFilters(): void {
    activeLibraryId.value = null
    searchQuery.value = ''
    creatorQuery.value = ''
    cacheOnly.value = false
    readStatus.value = 'ALL'
    sortBy.value = 'title'
  }

  function reset(): void {
    resetEpoch += 1
    dashboardAbortController?.abort()
    dashboardAbortController = null
    librariesAbortController?.abort()
    librariesAbortController = null
    seriesAbortController?.abort()
    seriesAbortController = null
    smartFiltersAbortController?.abort()
    smartFiltersAbortController = null
    dashboard.value = {
      onDeck: [],
      recentlyAdded: [],
      recentlyUpdated: [],
    }
    libraries.value = []
    seriesList.value = []
    seriesTotalCount.value = 0
    seriesPage.value = 0
    seriesHasMore.value = false
    seriesLoadingMore.value = false
    smartFilters.value = []
    dashboardLoading.value = false
    librariesLoading.value = false
    seriesLoading.value = false
    resetFilters()
  }

  return {
    dashboard,
    libraries,
    seriesList,
    seriesTotalCount,
    seriesPage,
    seriesPageSize,
    seriesHasMore,
    seriesLoadingMore,
    smartFilters,
    activeLibraryId,
    activeLibrary,
    searchQuery,
    creatorQuery,
    cacheOnly,
    readStatus,
    sortBy,
    dashboardLoading,
    librariesLoading,
    seriesLoading,
    loading,
    filteredSeries,
    fetchDashboard,
    fetchLibraries,
    fetchSeries,
    fetchMoreSeries,
    fetchSmartFilters,
    createLibrary,
    updateLibrary,
    removeLibrary,
    triggerScan: libraryApi.scanLibrary,
    setActiveLibrary,
    setSearchQuery,
    resetFilters,
    reset,
  }
})
