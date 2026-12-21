import { AxiosError } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as libraryApi from '@/api/library'
import { getTitleIndexLabel, useLibraryStore } from '@/stores/library'
import type { DashboardResponse, Library, Series, SmartFilterItem } from '@/types/models'

vi.mock('@/api/library', () => ({
  getDashboard: vi.fn(),
  getLibraries: vi.fn(),
  getSeriesList: vi.fn(),
  getSeriesPage: vi.fn(),
  getSmartFilters: vi.fn(),
  createLibrary: vi.fn(),
  updateLibrary: vi.fn(),
  deleteLibrary: vi.fn(),
  scanLibrary: vi.fn(),
}))

function makePagedSeries(
  items: Series[],
  overrides: Partial<libraryApi.PagedSeriesResponse> = {},
): libraryApi.PagedSeriesResponse {
  return {
    items,
    totalCount: items.length,
    page: 0,
    pageSize: 100,
    hasMore: false,
    ...overrides,
  }
}

function makeSeries(overrides: Partial<Series> = {}): Series {
  return {
    id: 1,
    libraryId: 1,
    title: '기본 작품',
    sortTitle: '기본 작품',
    titleLocked: false,
    coverLocked: false,
    localizedTitle: null,
    summary: null,
    author: null,
    artist: null,
    publisher: null,
    publicationStatus: 'ONGOING',
    ageRating: 'EVERYONE',
    coverPath: null,
    totalPages: 100,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function makeLibrary(overrides: Partial<Library> = {}): Library {
  return {
    id: 1,
    name: '만화',
    type: 'MANGA',
    groupingMode: 'AUTO_SERIES',
    defaultStorageType: 'LOCAL',
    watchPath: '/manga',
    deleteSourceAfterIngest: false,
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function makeSmartFilter(overrides: Partial<SmartFilterItem> = {}): SmartFilterItem {
  return {
    id: 1,
    name: '완결 작품',
    criteria: { statuses: ['COMPLETED'] },
    pinned: true,
    sortOrder: 0,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

describe('getTitleIndexLabel', () => {
  it('extracts Hangul initial consonants', () => {
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '가나다' }))).toBe('ㄱ')
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '쌍둥이' }))).toBe('ㅆ')
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '하늘' }))).toBe('ㅎ')
  })

  it('extracts uppercase Latin letters and falls back to # for digits/symbols', () => {
    expect(getTitleIndexLabel(makeSeries({ sortTitle: 'berserk' }))).toBe('B')
    expect(getTitleIndexLabel(makeSeries({ sortTitle: 'Zelda' }))).toBe('Z')
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '100인의 영웅' }))).toBe('#')
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '!느낌표' }))).toBe('#')
  })

  it('falls back to title when sortTitle is blank', () => {
    expect(getTitleIndexLabel(makeSeries({ sortTitle: '   ', title: '나루토' }))).toBe('ㄴ')
  })
})

describe('useLibraryStore', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('tracks dashboardLoading, librariesLoading, and seriesLoading independently with loading computed getter', async () => {
    const store = useLibraryStore()
    let resolveDashboard!: (value: DashboardResponse) => void
    let resolveLibraries!: (value: Library[]) => void
    let resolveSeries!: (value: libraryApi.PagedSeriesResponse) => void

    vi.mocked(libraryApi.getDashboard).mockImplementation(
      () => new Promise<DashboardResponse>((resolve) => { resolveDashboard = resolve }),
    )
    vi.mocked(libraryApi.getLibraries).mockImplementation(
      () => new Promise<Library[]>((resolve) => { resolveLibraries = resolve }),
    )
    vi.mocked(libraryApi.getSeriesPage).mockImplementation(
      () => new Promise<libraryApi.PagedSeriesResponse>((resolve) => { resolveSeries = resolve }),
    )

    const pDash = store.fetchDashboard()
    const pLibs = store.fetchLibraries()
    const pSeries = store.fetchSeries()

    expect(store.dashboardLoading).toBe(true)
    expect(store.librariesLoading).toBe(true)
    expect(store.seriesLoading).toBe(true)
    expect(store.loading).toBe(true)

    resolveDashboard({ onDeck: [], recentlyAdded: [], recentlyUpdated: [] })
    await pDash
    expect(store.dashboardLoading).toBe(false)
    expect(store.librariesLoading).toBe(true)
    expect(store.seriesLoading).toBe(true)
    expect(store.loading).toBe(true)

    resolveLibraries([makeLibrary()])
    await pLibs
    expect(store.librariesLoading).toBe(false)
    expect(store.seriesLoading).toBe(true)
    expect(store.loading).toBe(true)

    resolveSeries(makePagedSeries([makeSeries()]))
    await pSeries
    expect(store.seriesLoading).toBe(false)
    expect(store.loading).toBe(false)
  })

  it('aborts previous fetchSeries request and ignores CanceledError', async () => {
    const store = useLibraryStore()
    const signals: Array<AbortSignal | undefined> = []
    let rejectFirst!: (reason?: unknown) => void
    let resolveSecond!: (value: libraryApi.PagedSeriesResponse) => void

    vi.mocked(libraryApi.getSeriesPage)
      .mockImplementationOnce((_params, options) => {
        signals.push(options?.signal)
        return new Promise<libraryApi.PagedSeriesResponse>((_resolve, reject) => { rejectFirst = reject })
      })
      .mockImplementationOnce((_params, options) => {
        signals.push(options?.signal)
        return new Promise<libraryApi.PagedSeriesResponse>((resolve) => { resolveSecond = resolve })
      })

    const firstPromise = store.fetchSeries()
    const secondPromise = store.fetchSeries()

    expect(signals[0]?.aborted).toBe(true)
    expect(signals[1]?.aborted).toBe(false)

    rejectFirst(new AxiosError('canceled', 'ERR_CANCELED'))
    await expect(firstPromise).resolves.toEqual([])
    expect(store.seriesLoading).toBe(true)

    const expected = [makeSeries({ id: 2, title: '최신 결과', sortTitle: '최신 결과' })]
    resolveSecond(makePagedSeries(expected))
    await expect(secondPromise).resolves.toEqual(expected)
    expect(store.seriesList).toEqual(expected)
    expect(store.seriesLoading).toBe(false)
  })

  it('resets state, filters, and loading flags cleanly', () => {
    const store = useLibraryStore()
    store.dashboard = {
      onDeck: [],
      recentlyAdded: [makeSeries()],
      recentlyUpdated: [],
    }
    store.libraries = [makeLibrary()]
    store.seriesList = [makeSeries()]
    store.activeLibraryId = 1
    store.searchQuery = '검색어'
    store.cacheOnly = true
    store.readStatus = 'READING'
    store.sortBy = 'recent'
    store.dashboardLoading = true
    store.librariesLoading = true
    store.seriesLoading = true

    store.reset()

    expect(store.dashboard).toEqual({ onDeck: [], recentlyAdded: [], recentlyUpdated: [] })
    expect(store.libraries).toEqual([])
    expect(store.seriesList).toEqual([])
    expect(store.smartFilters).toEqual([])
    expect(store.activeLibraryId).toBeNull()
    expect(store.searchQuery).toBe('')
    expect(store.cacheOnly).toBe(false)
    expect(store.readStatus).toBe('ALL')
    expect(store.sortBy).toBe('title')
    expect(store.dashboardLoading).toBe(false)
    expect(store.librariesLoading).toBe(false)
    expect(store.seriesLoading).toBe(false)
    expect(store.loading).toBe(false)
  })

  it('aborts in-flight dashboard, libraries, smartFilters, and series fetches on reset and ignores delayed responses', async () => {
    const store = useLibraryStore()
    const signals: Record<string, AbortSignal | undefined> = {}
    let resolveDashboard!: (value: DashboardResponse) => void
    let resolveLibraries!: (value: Library[]) => void
    let resolveSmartFilters!: (value: SmartFilterItem[]) => void
    let resolveSeries!: (value: libraryApi.PagedSeriesResponse) => void

    vi.mocked(libraryApi.getDashboard).mockImplementation((options) => {
      signals.dashboard = options?.signal
      return new Promise<DashboardResponse>((resolve) => { resolveDashboard = resolve })
    })
    vi.mocked(libraryApi.getLibraries).mockImplementation((options) => {
      signals.libraries = options?.signal
      return new Promise<Library[]>((resolve) => { resolveLibraries = resolve })
    })
    vi.mocked(libraryApi.getSmartFilters).mockImplementation((options) => {
      signals.smartFilters = options?.signal
      return new Promise<SmartFilterItem[]>((resolve) => { resolveSmartFilters = resolve })
    })
    vi.mocked(libraryApi.getSeriesPage).mockImplementation((_params, options) => {
      signals.series = options?.signal
      return new Promise<libraryApi.PagedSeriesResponse>((resolve) => { resolveSeries = resolve })
    })

    const pDash = store.fetchDashboard()
    const pLibs = store.fetchLibraries()
    const pFilters = store.fetchSmartFilters()
    const pSeries = store.fetchSeries()

    expect(signals.dashboard?.aborted).toBe(false)
    expect(signals.libraries?.aborted).toBe(false)
    expect(signals.smartFilters?.aborted).toBe(false)
    expect(signals.series?.aborted).toBe(false)

    // 로그아웃 / 계정 전환으로 reset() 호출
    store.reset()

    expect(signals.dashboard?.aborted).toBe(true)
    expect(signals.libraries?.aborted).toBe(true)
    expect(signals.smartFilters?.aborted).toBe(true)
    expect(signals.series?.aborted).toBe(true)

    // reset 이후 뒤늦게 도착한 이전 계정 응답
    resolveDashboard({
      onDeck: [],
      recentlyAdded: [makeSeries({ id: 101, title: '이전 계정 작품' })],
      recentlyUpdated: [],
    })
    resolveLibraries([makeLibrary({ id: 101, name: '이전 계정 라이브러리' })])
    resolveSmartFilters([makeSmartFilter({ id: 101, name: '이전 계정 필터' })])
    resolveSeries(makePagedSeries([makeSeries({ id: 101, title: '이전 계정 작품' })]))

    await Promise.all([pDash, pLibs, pFilters, pSeries])

    expect(store.dashboard).toEqual({ onDeck: [], recentlyAdded: [], recentlyUpdated: [] })
    expect(store.libraries).toEqual([])
    expect(store.smartFilters).toEqual([])
    expect(store.seriesList).toEqual([])
    expect(store.dashboardLoading).toBe(false)
    expect(store.librariesLoading).toBe(false)
    expect(store.seriesLoading).toBe(false)
    expect(store.loading).toBe(false)
  })

  it('loads paginated series and appends deduplicated next page via fetchMoreSeries', async () => {
    const store = useLibraryStore()
    vi.mocked(libraryApi.getSeriesPage)
      .mockResolvedValueOnce(
        makePagedSeries(
          [makeSeries({ id: 1, title: '작품 1', sortTitle: '작품 1' })],
          { totalCount: 2, page: 0, pageSize: 1, hasMore: true },
        ),
      )
      .mockResolvedValueOnce(
        makePagedSeries(
          [
            makeSeries({ id: 1, title: '작품 1', sortTitle: '작품 1' }),
            makeSeries({ id: 2, title: '작품 2', sortTitle: '작품 2' }),
          ],
          { totalCount: 2, page: 1, pageSize: 1, hasMore: false },
        ),
      )

    await store.fetchSeries()
    expect(store.seriesList.map((s) => s.id)).toEqual([1])
    expect(store.seriesTotalCount).toBe(2)
    expect(store.seriesHasMore).toBe(true)

    await store.fetchMoreSeries()
    expect(store.seriesList.map((s) => s.id)).toEqual([1, 2])
    expect(store.seriesPage).toBe(1)
    expect(store.seriesHasMore).toBe(false)
    expect(libraryApi.getSeriesPage).toHaveBeenNthCalledWith(
      1,
      expect.objectContaining({ page: 0, size: 100 }),
      expect.any(Object),
    )
    expect(libraryApi.getSeriesPage).toHaveBeenNthCalledWith(
      2,
      expect.objectContaining({ page: 1, size: 100 }),
      expect.any(Object),
    )
  })
})
