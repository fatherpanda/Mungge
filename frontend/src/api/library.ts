import apiClient from './client'
import type {
  AgeRating,
  BatchReadResponse,
  Chapter,
  ChapterPage,
  CustomShelf,
  DashboardResponse,
  DownloadStatusResponse,
  Library,
  LibraryScanReport,
  LibraryUpsertPayload,
  PublicationStatus,
  ReadingListDetail,
  ReadingListItem,
  ReadingListSummary,
  ReadingProgress,
  ReadStatusFilter,
  Series,
  SeriesDetailResponse,
  SmartFilterCriteria,
  SmartFilterItem,
  SourceCleanupTarget,
} from '@/types/models'

export type {
  BatchReadResponse,
  CustomShelf,
  ReadingListDetail,
  ReadingListItem,
  ReadingListSummary,
  ReadStatusFilter,
  SmartFilterCriteria,
  SmartFilterItem,
}

export interface SeriesQueryParams {
  libraryId?: number
  query?: string
  creator?: string
  cacheOnly?: boolean
  sort?: 'recent' | 'title' | 'progress'
  statuses?: PublicationStatus[]
  ageRatings?: AgeRating[]
  tags?: string[]
  readStatus?: ReadStatusFilter
  smartFilterId?: number
  page?: number
  size?: number
}

export interface PagedSeriesResponse {
  items: Series[]
  totalCount: number
  page: number
  pageSize: number
  hasMore: boolean
}

export interface RequestOptions {
  signal?: AbortSignal
}

export interface ProgressUpdatePayload {
  currentPage: number
  totalPages: number
  isCompleted?: boolean
  expectedRevision: number
  contentVersion?: number
}

export async function getDashboard(options?: RequestOptions): Promise<DashboardResponse> {
  const { data } = await apiClient.get<DashboardResponse>('/dashboard', {
    signal: options?.signal,
  })
  return data
}

export async function getLibraries(options?: RequestOptions): Promise<Library[]> {
  const { data } = await apiClient.get<Library[]>('/libraries', {
    signal: options?.signal,
  })
  return data
}

export async function createLibrary(payload: LibraryUpsertPayload): Promise<Library> {
  const { data } = await apiClient.post<Library>('/libraries', payload)
  return data
}

export async function updateLibrary(id: number, payload: LibraryUpsertPayload): Promise<Library> {
  const { data } = await apiClient.put<Library>(`/libraries/${id}`, payload)
  return data
}

export async function deleteLibrary(id: number, deleteRemote = false): Promise<void> {
  await apiClient.delete(`/libraries/${id}`, { params: { deleteRemote } })
}

export async function scanLibrary(id: number): Promise<LibraryScanReport> {
  const { data } = await apiClient.post<LibraryScanReport>(`/libraries/${id}/scan`, undefined, { timeout: 0 })
  return data
}

export async function previewSourceCleanup(libraryId: number | null, watchPaths: string[]): Promise<SourceCleanupTarget[]> {
  const { data } = await apiClient.post<SourceCleanupTarget[]>(
    '/libraries/source-cleanup-preview', { libraryId, watchPaths }, { timeout: 0 },
  )
  return data
}

function serializeSeriesQueryParams(params?: SeriesQueryParams) {
  if (!params) return undefined
  return {
    libraryId: params.libraryId,
    query: params.query || undefined,
    creator: params.creator || undefined,
    cacheOnly: params.cacheOnly || undefined,
    sort: params.sort,
    statuses: params.statuses?.length ? params.statuses.join(',') : undefined,
    ageRatings: params.ageRatings?.length ? params.ageRatings.join(',') : undefined,
    tags: params.tags?.length ? params.tags.join(',') : undefined,
    readStatus: params.readStatus && params.readStatus !== 'ALL' ? params.readStatus : undefined,
    smartFilterId: params.smartFilterId,
    page: params.page,
    size: params.size,
  }
}

function parseHeaderNumber(value: unknown, fallback: number): number {
  const num = Number(value)
  return Number.isFinite(num) && num >= 0 ? num : fallback
}

export async function getSeriesPage(
  params?: SeriesQueryParams,
  options?: RequestOptions,
): Promise<PagedSeriesResponse> {
  const response = await apiClient.get<Series[]>('/series', {
    params: serializeSeriesQueryParams(params),
    signal: options?.signal,
  })
  const items = response.data
  const headers = response.headers ?? {}
  const totalCount = parseHeaderNumber(headers['x-total-count'], items.length)
  const page = parseHeaderNumber(headers['x-page'], params?.page ?? 0)
  const pageSize = parseHeaderNumber(headers['x-page-size'], params?.size ?? items.length)
  const rawHasMore = headers['x-has-more']
  const hasMore = rawHasMore !== undefined ? String(rawHasMore).toLowerCase() === 'true' : false
  return { items, totalCount, page, pageSize, hasMore }
}

export async function getSeriesList(
  params?: SeriesQueryParams,
  options?: RequestOptions,
): Promise<Series[]> {
  const { items } = await getSeriesPage(params, options)
  return items
}

export async function getSeriesDetail(
  id: number,
  options?: RequestOptions,
): Promise<SeriesDetailResponse> {
  const { data } = await apiClient.get<SeriesDetailResponse>(`/series/${id}`, {
    signal: options?.signal,
  })
  return data
}

export async function getChapter(chapterId: number, options?: RequestOptions): Promise<Chapter> {
  const { data } = await apiClient.get<Chapter>(`/chapters/${chapterId}`, {
    signal: options?.signal,
  })
  return data
}

export async function getChapterPages(
  chapterId: number,
  options?: RequestOptions,
): Promise<ChapterPage[]> {
  const { data } = await apiClient.get<ChapterPage[]>(`/chapters/${chapterId}/pages`, {
    signal: options?.signal,
  })
  return data
}

export function getChapterPageImageUrl(chapterId: number, pageNumber: number, version?: number): string {
  return `/api/chapters/${chapterId}/pages/${pageNumber}${version === undefined ? '' : `?version=${version}`}`
}

export function getChapterPageThumbnailUrl(chapterId: number, pageNumber: number, version?: number): string {
  return `${getChapterPageImageUrl(chapterId, pageNumber)}/thumbnail${version === undefined ? '' : `?version=${version}`}`
}

export function getCoverImageUrl(coverPath: string | null | undefined, version?: string | null): string | null {
  if (!coverPath) return null
  if (coverPath.startsWith('http://') || coverPath.startsWith('https://') || coverPath.startsWith('/api/')) {
    return version ? `${coverPath}?v=${encodeURIComponent(version)}` : coverPath
  }
  const normalized = coverPath.startsWith('/') ? coverPath : `/${coverPath}`
  const base = `/api/thumbnails${normalized}`
  return version ? `${base}?v=${encodeURIComponent(version)}` : base
}

export async function setChapterCover(chapterId: number, pageNumber: number): Promise<void> {
  await apiClient.put(`/chapters/${chapterId}/cover`, { pageNumber })
}

export async function saveReadingProgress(
  chapterId: number,
  payload: ProgressUpdatePayload,
  keepalive = false,
): Promise<ReadingProgress> {
  const { data } = await apiClient.put<ReadingProgress>(
    `/chapters/${chapterId}/progress`,
    payload,
    keepalive ? { adapter: 'fetch', fetchOptions: { keepalive: true } } : undefined,
  )
  return data
}

export async function prefetchChapter(chapterId: number): Promise<void> {
  await apiClient.post(`/chapters/${chapterId}/prefetch`)
}

/**
 * 챕터의 Google Drive 다운로드 및 복호화 진행 상태를 조회합니다.
 */
export async function getChapterDownloadStatus(chapterId: number): Promise<DownloadStatusResponse> {
  const { data } = await apiClient.get<DownloadStatusResponse>(`/chapters/${chapterId}/download-status`)
  return data
}

/**
 * 챕터의 로컬 영구 보관(핀) 상태를 설정합니다. (true: 캐시 자동 삭제 제외 및 필요 시 다운로드)
 */
export async function setChapterPin(chapterId: number, pinned: boolean): Promise<Chapter> {
  const { data } = await apiClient.put<Chapter>(`/chapters/${chapterId}/pin`, { pinned })
  return data
}

export interface SeriesUpdatePayload {
  title: string
  titleLocked?: boolean
  coverLocked?: boolean
  sortTitle?: string | null
  localizedTitle?: string | null
  author?: string | null
  artist?: string | null
  publisher?: string | null
  summary?: string | null
  publicationStatus?: 'ONGOING' | 'COMPLETED' | 'HIATUS'
  ageRating?: 'EVERYONE' | 'TEEN' | 'MATURE' | 'ADULT'
  tags?: string[]
}

export async function updateSeries(id: number, payload: SeriesUpdatePayload): Promise<Series> {
  const { data } = await apiClient.put<Series>(`/series/${id}`, payload)
  return data
}

export async function uploadSeriesCover(seriesId: number, file: File): Promise<Series> {
  const formData = new FormData()
  formData.append('file', file)
  const { data } = await apiClient.post<Series>(`/series/${seriesId}/cover`, formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
  return data
}

export interface SeriesBulkUpdatePayload {
  seriesIds: number[]
  author?: string
  publicationStatus?: PublicationStatus
  addTags?: string[]
  removeTags?: string[]
}

export async function updateSeriesInBulk(payload: SeriesBulkUpdatePayload): Promise<number> {
  const { data } = await apiClient.put<{ updatedCount: number }>('/series/bulk', payload)
  return data.updatedCount
}

export async function deleteSeries(id: number, deleteRemote = false): Promise<void> {
  await apiClient.delete(`/series/${id}`, { params: { deleteRemote } })
}

export async function deleteChapter(id: number, deleteRemote = false): Promise<void> {
  await apiClient.delete(`/chapters/${id}`, { params: { deleteRemote } })
}

export async function getWantToReadList(): Promise<Series[]> {
  const { data } = await apiClient.get<Series[]>('/want-to-read')
  return data
}

export async function getWantToReadStatus(
  seriesId: number,
  options?: RequestOptions,
): Promise<boolean> {
  const { data } = await apiClient.get<{ wantToRead: boolean }>(`/want-to-read/${seriesId}/status`, {
    signal: options?.signal,
  })
  return data.wantToRead
}

export async function addWantToRead(seriesId: number): Promise<void> {
  await apiClient.post(`/want-to-read/${seriesId}`)
}

export async function removeWantToRead(seriesId: number): Promise<void> {
  await apiClient.delete(`/want-to-read/${seriesId}`)
}

export interface PageBookmark {
  id: number
  chapterId: number
  seriesId: number
  seriesTitle: string
  chapterTitle: string
  pageNumber: number
  label: string | null
  createdAt: string
}

export async function getBookmarks(
  chapterId?: number,
  options?: RequestOptions,
): Promise<PageBookmark[]> {
  const { data } = await apiClient.get<PageBookmark[]>('/bookmarks', {
    params: chapterId ? { chapterId } : undefined,
    signal: options?.signal,
  })
  return data
}

export async function upsertBookmark(
  chapterId: number,
  pageNumber: number,
  label?: string,
  contentVersion?: number,
): Promise<PageBookmark> {
  const { data } = await apiClient.post<PageBookmark>(`/chapters/${chapterId}/bookmarks`, {
    pageNumber,
    label,
    contentVersion,
  })
  return data
}

export async function deleteBookmark(bookmarkId: number): Promise<void> {
  await apiClient.delete(`/bookmarks/${bookmarkId}`)
}

export interface CollectionItem {
  id: number
  name: string
  description: string | null
  seriesCount: number
  series: Series[]
  createdAt: string
}

export async function getCollections(): Promise<CollectionItem[]> {
  const { data } = await apiClient.get<CollectionItem[]>('/collections')
  return data
}

export async function createCollection(name: string, description?: string): Promise<CollectionItem> {
  const { data } = await apiClient.post<CollectionItem>('/collections', { name, description })
  return data
}

export async function updateCollection(
  id: number,
  payload: { name: string; description?: string },
): Promise<CollectionItem> {
  const { data } = await apiClient.put<CollectionItem>(`/collections/${id}`, payload)
  return data
}

export async function deleteCollection(id: number): Promise<void> {
  await apiClient.delete(`/collections/${id}`)
}

export async function addSeriesToCollection(collectionId: number, seriesId: number): Promise<CollectionItem> {
  const { data } = await apiClient.post<CollectionItem>(`/collections/${collectionId}/series/${seriesId}`)
  return data
}

export async function removeSeriesFromCollection(collectionId: number, seriesId: number): Promise<CollectionItem> {
  const { data } = await apiClient.delete<CollectionItem>(`/collections/${collectionId}/series/${seriesId}`)
  return data
}

export async function markChapterRead(chapterId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.post<BatchReadResponse>(`/chapters/${chapterId}/read`)
  return data
}

export async function markChapterUnread(chapterId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.delete<BatchReadResponse>(`/chapters/${chapterId}/read`)
  return data
}

export async function markPreviousChaptersRead(chapterId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.post<BatchReadResponse>(`/chapters/${chapterId}/read-previous`)
  return data
}

export async function markVolumeRead(volumeId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.post<BatchReadResponse>(`/volumes/${volumeId}/read`)
  return data
}

export async function markVolumeUnread(volumeId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.delete<BatchReadResponse>(`/volumes/${volumeId}/read`)
  return data
}

export async function markSeriesRead(seriesId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.post<BatchReadResponse>(`/series/${seriesId}/read`)
  return data
}

export async function markSeriesUnread(seriesId: number): Promise<BatchReadResponse> {
  const { data } = await apiClient.delete<BatchReadResponse>(`/series/${seriesId}/read`)
  return data
}

export async function getReadingLists(): Promise<ReadingListSummary[]> {
  const { data } = await apiClient.get<ReadingListSummary[]>('/reading-lists')
  return data
}

export async function createReadingList(payload: {
  name: string
  description?: string
}): Promise<ReadingListSummary> {
  const { data } = await apiClient.post<ReadingListSummary>('/reading-lists', payload)
  return data
}

export async function getReadingListDetail(
  id: number,
  options?: RequestOptions,
): Promise<ReadingListDetail> {
  const { data } = await apiClient.get<ReadingListDetail>(`/reading-lists/${id}`, {
    signal: options?.signal,
  })
  return data
}

export async function updateReadingList(
  id: number,
  payload: { name: string; description?: string },
): Promise<ReadingListSummary> {
  const { data } = await apiClient.put<ReadingListSummary>(`/reading-lists/${id}`, payload)
  return data
}

export async function deleteReadingList(id: number): Promise<void> {
  await apiClient.delete(`/reading-lists/${id}`)
}

export async function addReadingListItems(
  id: number,
  payload: { chapterIds?: number[]; volumeId?: number; seriesId?: number },
): Promise<ReadingListDetail> {
  const { data } = await apiClient.post<ReadingListDetail>(`/reading-lists/${id}/items`, payload)
  return data
}

export async function reorderReadingListItems(
  id: number,
  chapterIds: number[],
): Promise<ReadingListDetail> {
  const { data } = await apiClient.put<ReadingListDetail>(`/reading-lists/${id}/items/reorder`, {
    chapterIds,
  })
  return data
}

export async function removeReadingListItem(
  id: number,
  chapterId: number,
): Promise<ReadingListDetail> {
  const { data } = await apiClient.delete<ReadingListDetail>(`/reading-lists/${id}/items/${chapterId}`)
  return data
}

export async function getSmartFilters(options?: RequestOptions): Promise<SmartFilterItem[]> {
  const { data } = await apiClient.get<SmartFilterItem[]>('/smart-filters', {
    signal: options?.signal,
  })
  return data
}

export async function createSmartFilter(payload: {
  name: string
  criteria: SmartFilterCriteria
  pinned?: boolean
}): Promise<SmartFilterItem> {
  const { data } = await apiClient.post<SmartFilterItem>('/smart-filters', payload)
  return data
}

export async function updateSmartFilter(
  id: number,
  payload: {
    name?: string
    criteria?: SmartFilterCriteria
    pinned?: boolean
    sortOrder?: number
  },
): Promise<SmartFilterItem> {
  const { data } = await apiClient.put<SmartFilterItem>(`/smart-filters/${id}`, payload)
  return data
}

export async function reorderSmartFilters(filterIds: number[]): Promise<SmartFilterItem[]> {
  const { data } = await apiClient.put<SmartFilterItem[]>('/smart-filters/reorder', {
    filterIds,
  })
  return data
}

export async function deleteSmartFilter(id: number): Promise<void> {
  await apiClient.delete(`/smart-filters/${id}`)
}
