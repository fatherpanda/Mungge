import { AxiosError, type AxiosResponse } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as libraryApi from '@/api/library'
import { useReaderStore } from '@/stores/reader'
import type { Chapter, ReadingListDetail, ReadingProgress } from '@/types/models'

vi.mock('@/api/library', () => ({
  getChapter: vi.fn(),
  getChapterPages: vi.fn(),
  getSeriesDetail: vi.fn(),
  getReadingListDetail: vi.fn(),
  saveReadingProgress: vi.fn(),
  setChapterCover: vi.fn(),
  prefetchChapter: vi.fn(),
}))

function makeChapter(overrides: Partial<Chapter> = {}): Chapter {
  return {
    id: 10,
    libraryId: 1,
    volumeId: 1,
    seriesId: 1,
    chapterNumber: 1,
    title: '1화',
    totalPages: 20,
    fileSize: 1024,
    fileFormat: 'CBZ',
    storageType: 'LOCAL',
    localPath: '/manga/1.cbz',
    gdriveFileId: null,
    encryptedName: null,
    originalFilename: '1.cbz',
    isCached: true,
    cachedAt: null,
    lastAccessedAt: null,
    coverPath: null,
    updatedAt: '2026-01-01T00:00:00Z',
    progressRevision: 1,
    progress: null,
    ...overrides,
  }
}

function makeProgress(overrides: Partial<ReadingProgress> = {}): ReadingProgress {
  return {
    userId: 1,
    chapterId: 10,
    currentPage: 5,
    totalPages: 20,
    isCompleted: false,
    completedAt: null,
    lastReadAt: '2026-01-01T00:00:00Z',
    revision: 2,
    ...overrides,
  }
}

describe('useReaderStore', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('serializes concurrent saveProgress calls with updated expectedRevision', async () => {
    const store = useReaderStore()
    const chapter = makeChapter({ id: 10, totalPages: 20, progressRevision: 1 })
    vi.mocked(libraryApi.getChapter).mockResolvedValue(chapter)
    vi.mocked(libraryApi.getChapterPages).mockResolvedValue([])
    vi.mocked(libraryApi.getSeriesDetail).mockResolvedValue({
      series: {
        id: 1,
        libraryId: 1,
        title: '테스트 시리즈',
        sortTitle: '테스트 시리즈',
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
        totalPages: 20,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      volumes: [],
      chapters: [chapter],
    })

    await store.loadChapter(10)

    let resolveFirst!: (value: ReadingProgress) => void
    const observedRevisions: number[] = []

    vi.mocked(libraryApi.saveReadingProgress)
      .mockImplementationOnce((_chapterId, payload) => {
        observedRevisions.push(payload.expectedRevision)
        return new Promise<ReadingProgress>((resolve) => {
          resolveFirst = resolve
        })
      })
      .mockImplementationOnce(async (_chapterId, payload) => {
        observedRevisions.push(payload.expectedRevision)
        return makeProgress({ currentPage: payload.currentPage, revision: 3 })
      })

    store.setCurrentPage(5)
    const firstSave = store.saveProgress()
    store.setCurrentPage(8)
    const secondSave = store.saveProgress()

    // Second save must wait until first save resolves
    expect(libraryApi.saveReadingProgress).toHaveBeenCalledTimes(1)
    expect(observedRevisions).toEqual([1])

    resolveFirst(makeProgress({ currentPage: 5, revision: 2 }))
    await Promise.all([firstSave, secondSave])

    expect(libraryApi.saveReadingProgress).toHaveBeenCalledTimes(2)
    expect(observedRevisions).toEqual([1, 2])
    expect(store.currentChapter?.progress?.currentPage).toBe(8)
    expect(store.progressConflict).toBe(false)
  })

  it('marks progressConflict on 409 response and skips further saves', async () => {
    const store = useReaderStore()
    const chapter = makeChapter({ id: 10, totalPages: 20, progressRevision: 4 })
    vi.mocked(libraryApi.getChapter).mockResolvedValue(chapter)
    vi.mocked(libraryApi.getChapterPages).mockResolvedValue([])
    vi.mocked(libraryApi.getSeriesDetail).mockResolvedValue({
      series: {
        id: 1,
        libraryId: 1,
        title: '테스트 시리즈',
        sortTitle: '테스트 시리즈',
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
        totalPages: 20,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      volumes: [],
      chapters: [chapter],
    })

    await store.loadChapter(10)

    const conflictError = new AxiosError(
      'Conflict',
      'ERR_BAD_REQUEST',
      undefined,
      undefined,
      { status: 409 } as AxiosResponse,
    )
    vi.mocked(libraryApi.saveReadingProgress).mockRejectedValueOnce(conflictError)

    store.setCurrentPage(6)
    await store.saveProgress()

    expect(store.progressConflict).toBe(true)

    // Further saves should be no-ops while conflicted
    store.setCurrentPage(7)
    await store.saveProgress()
    expect(libraryApi.saveReadingProgress).toHaveBeenCalledTimes(1)
  })

  it('ignores stale loadReadingListContext responses via request sequence guard', async () => {
    const store = useReaderStore()
    let resolveFirst!: (value: ReadingListDetail) => void
    let resolveSecond!: (value: ReadingListDetail) => void

    vi.mocked(libraryApi.getReadingListDetail)
      .mockImplementationOnce(
        () => new Promise<ReadingListDetail>((resolve) => { resolveFirst = resolve }),
      )
      .mockImplementationOnce(
        () => new Promise<ReadingListDetail>((resolve) => { resolveSecond = resolve }),
      )

    const p1 = store.loadReadingListContext(1)
    const p2 = store.loadReadingListContext(2)

    const list2: ReadingListDetail = {
      id: 2,
      name: '리스트 2',
      description: null,
      itemCount: 0,
      completedCount: 0,
      resumeChapterId: null,
      items: [],
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
    }
    const list1: ReadingListDetail = {
      ...list2,
      id: 1,
      name: '리스트 1',
    }

    resolveSecond(list2)
    await p2
    expect(store.readingListDetail?.id).toBe(2)

    // Stale response from list 1 must not overwrite list 2
    resolveFirst(list1)
    await p1
    expect(store.readingListDetail?.id).toBe(2)
  })
})
