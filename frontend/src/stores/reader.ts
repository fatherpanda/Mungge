import { t } from '@/i18n'
import { isAxiosError } from 'axios'
import { computed, reactive, ref } from 'vue'
import { defineStore } from 'pinia'
import * as libraryApi from '@/api/library'
import type { Chapter, ChapterPage, ReadingListDetail, ReadingProgress, Series } from '@/types/models'

interface ProgressSnapshot {
  progress: ReadingProgress | null
  revision: number
  conflicted: boolean
}

export const useReaderStore = defineStore('reader', () => {
  const currentSeries = ref<Series | null>(null)
  const currentChapter = ref<Chapter | null>(null)
  const seriesChapters = ref<Chapter[]>([])
  const readingListDetail = ref<ReadingListDetail | null>(null)
  const pages = ref<ChapterPage[]>([])
  const currentPage = ref(1)
  const chromeVisible = ref(true)
  const settingsPopupOpen = ref(false)
  const chapterDrawerOpen = ref(false)
  const loading = ref(false)
  const errorMessage = ref<string | null>(null)
  const progressSaves = new Map<number, Promise<void>>()
  const progressSnapshots = reactive(new Map<number, ProgressSnapshot>())
  let chapterLoad = 0
  let readingListLoad = 0

  const activeReadingListId = computed(() => readingListDetail.value?.id ?? null)

  const totalPages = computed(() => currentChapter.value?.totalPages ?? pages.value.length)
  const progressConflict = computed(() => currentChapter.value !== null &&
    progressSnapshots.get(currentChapter.value.id)?.conflicted === true)
  const progressPercent = computed(() => {
    if (totalPages.value <= 0) return 0
    return Math.min(100, Math.round((currentPage.value / totalPages.value) * 100))
  })

  const readingListIndex = computed(() => {
    if (!readingListDetail.value || !currentChapter.value) return -1
    return readingListDetail.value.items.findIndex(
      (item) => item.chapter.id === currentChapter.value?.id,
    )
  })

  const readingListPosition = computed<{ index: number; total: number; name: string } | null>(() => {
    if (!readingListDetail.value) return null
    const idx = readingListIndex.value
    if (idx < 0) return null
    return {
      index: idx + 1,
      total: readingListDetail.value.items.length,
      name: readingListDetail.value.name,
    }
  })

  const currentChapterIndex = computed(() => {
    if (!currentChapter.value) return -1
    return seriesChapters.value.findIndex((c) => c.id === currentChapter.value?.id)
  })

  const prevChapter = computed<Chapter | null>(() => {
    const listIdx = readingListIndex.value
    if (readingListDetail.value && listIdx >= 0) {
      return listIdx > 0 ? readingListDetail.value.items[listIdx - 1].chapter : null
    }
    const idx = currentChapterIndex.value
    return idx > 0 ? seriesChapters.value[idx - 1] : null
  })

  const nextChapter = computed<Chapter | null>(() => {
    const listIdx = readingListIndex.value
    if (readingListDetail.value && listIdx >= 0) {
      const items = readingListDetail.value.items
      return listIdx < items.length - 1 ? items[listIdx + 1].chapter : null
    }
    const idx = currentChapterIndex.value
    if (idx < 0 || idx >= seriesChapters.value.length - 1) return null
    return seriesChapters.value[idx + 1]
  })

  async function loadReadingListContext(listId: number | null): Promise<void> {
    const load = ++readingListLoad
    if (listId === null || !Number.isFinite(listId) || listId <= 0) {
      readingListDetail.value = null
      return
    }
    try {
      const detail = await libraryApi.getReadingListDetail(listId)
      if (load !== readingListLoad) return
      readingListDetail.value = detail
    } catch {
      if (load !== readingListLoad) return
      readingListDetail.value = null
    }
  }

  async function loadChapter(chapterId: number): Promise<void> {
    const load = ++chapterLoad
    loading.value = true
    errorMessage.value = null
    try {
      await progressSaves.get(chapterId)
      const [chapter, chapterPages] = await Promise.all([
        libraryApi.getChapter(chapterId),
        libraryApi.getChapterPages(chapterId),
      ])
      if (load !== chapterLoad) return
      rememberProgressSnapshot(chapter)
      currentChapter.value = chapter
      pages.value = chapterPages
      setCurrentPage(chapter.progress?.currentPage ?? 1)

      if (chapter.seriesId && currentSeries.value?.id !== chapter.seriesId) {
        const detail = await libraryApi.getSeriesDetail(chapter.seriesId)
        if (load !== chapterLoad) return
        currentSeries.value = detail.series
        seriesChapters.value = detail.chapters
      }
    } catch {
      if (load !== chapterLoad) return
      currentChapter.value = null
      pages.value = []
      errorMessage.value = t('reader.chapterLoadFailed')
    } finally {
      if (load === chapterLoad) loading.value = false
    }
  }

  function setCurrentPage(page: number): void {
    const maxPage = Math.max(1, totalPages.value)
    currentPage.value = Math.min(Math.max(1, page), maxPage)
  }

  function rememberProgressSnapshot(chapter: Chapter): void {
    progressSnapshots.set(chapter.id, {
      progress: chapter.progress ?? null,
      revision: chapter.progressRevision ?? 0,
      conflicted: false,
    })
  }

  function showWebtoonChapter(chapter: Chapter, page: number): void {
    if (!progressSnapshots.has(chapter.id)) {
      rememberProgressSnapshot(seriesChapters.value.find(item => item.id === chapter.id) ?? chapter)
    }
    currentChapter.value = { ...chapter, progress: progressSnapshots.get(chapter.id)?.progress ?? null }
    if (pages.value[0]?.chapterId !== chapter.id) pages.value = []
    setCurrentPage(page)
  }

  async function saveProgress(keepalive = false, preserveCompletion = false): Promise<void> {
    const chapter = currentChapter.value
    const page = currentPage.value
    const total = totalPages.value
    if (!chapter || total <= 0) return
    const chapterId = chapter.id
    const snapshot = progressSnapshots.get(chapterId)
    if (!snapshot || snapshot.conflicted) return

    const writeProgress = async () => {
      if (snapshot.conflicted) return
      try {
        const progress = await libraryApi.saveReadingProgress(chapterId, {
          currentPage: page,
          totalPages: total,
          isCompleted: page >= total || (preserveCompletion && snapshot.progress?.isCompleted === true),
          expectedRevision: snapshot.revision,
          ...(chapter.contentVersion === undefined ? {} : { contentVersion: chapter.contentVersion }),
        }, keepalive)
        snapshot.progress = progress
        snapshot.revision = progress.revision ?? snapshot.revision
        if (currentChapter.value?.id === chapterId && progressSnapshots.get(chapterId) === snapshot) {
          currentChapter.value = { ...currentChapter.value, progress }
        }
      } catch (error) {
        if (isAxiosError(error) && error.response?.status === 409) {
          snapshot.conflicted = true
        }
      }
    }

    const previous = progressSaves.get(chapterId)
    const save = previous ? previous.then(writeProgress) : writeProgress()
    progressSaves.set(chapterId, save)
    await save
    if (progressSaves.get(chapterId) === save) {
      progressSaves.delete(chapterId)
    }
  }

  async function setCurrentPageAsCover(): Promise<void> {
    if (!currentChapter.value) return
    await libraryApi.setChapterCover(currentChapter.value.id, currentPage.value)
  }

  async function prefetchNextChapter(): Promise<void> {
    if (!nextChapter.value) return
    await libraryApi.prefetchChapter(nextChapter.value.id)
  }

  function toggleChrome(): void {
    chromeVisible.value = !chromeVisible.value
  }

  function reset(): void {
    chapterLoad++
    readingListLoad++
    loading.value = false
    currentSeries.value = null
    currentChapter.value = null
    seriesChapters.value = []
    readingListDetail.value = null
    pages.value = []
    currentPage.value = 1
    progressSnapshots.clear()
    chromeVisible.value = true
    settingsPopupOpen.value = false
    chapterDrawerOpen.value = false
    errorMessage.value = null
  }

  return {
    currentSeries,
    currentChapter,
    seriesChapters,
    readingListDetail,
    activeReadingListId,
    readingListPosition,
    pages,
    currentPage,
    chromeVisible,
    settingsPopupOpen,
    chapterDrawerOpen,
    loading,
    errorMessage,
    totalPages,
    progressPercent,
    progressConflict,
    prevChapter,
    nextChapter,
    loadChapter,
    loadReadingListContext,
    setCurrentPage,
    showWebtoonChapter,
    saveProgress,
    setCurrentPageAsCover,
    prefetchNextChapter,
    toggleChrome,
    reset,
  }
})
