<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ReaderSettingsPopup from '@/components/ReaderSettingsPopup.vue'
import ReaderThumbnailStrip from '@/components/ReaderThumbnailStrip.vue'
import ChapterDrawer from '@/components/ChapterDrawer.vue'
import AppIcon from '@/components/AppIcon.vue'
import { useReaderSettings } from '@/composables/useReaderSettings'
import { useReaderNavigation } from '@/composables/useReaderNavigation'
import { useReaderPreload } from '@/composables/useReaderPreload'
import { useReaderInput, type StageZone } from '@/composables/useReaderInput'
import { useChapterDownloadPolling } from '@/composables/useChapterDownloadPolling'
import { useWebtoonPosition } from '@/composables/useWebtoonPosition'
import {
  deleteBookmark,
  getBookmarks,
  getChapterDownloadStatus,
  getChapterPageImageUrl,
  getChapterPages,
  prefetchChapter,
  upsertBookmark,
  type PageBookmark,
} from '@/api/library'
import { useReaderStore } from '@/stores/reader'
import type { Chapter, ChapterPage, ReaderSettingKey, ResolvedReaderSettings } from '@/types/models'

const route = useRoute()
const router = useRouter()
const readerStore = useReaderStore()

const toastMessage = ref<string | null>(null)
let toastTimer: ReturnType<typeof setTimeout> | null = null
let progressSaveTimer: ReturnType<typeof setTimeout> | null = null
let prefetchHideTimer: ReturnType<typeof setTimeout> | null = null

const chapterDownloadPolling = useChapterDownloadPolling()
const prefetchPolling = useChapterDownloadPolling()
const prefetchLineVisible = ref(false)
const preparingChapter = ref(false)
const webtoonDownloadOverlayVisible = ref(false)
let webtoonDownloadRequestSeq = 0
const initializingChapter = ref(true)
const movingChapter = ref(false)
let webtoonRouteUpdate: number | null = null
let chapterInitialization: AbortController | null = null
const loadedPages = ref<Set<number>>(new Set())
const failedPages = ref<Set<number>>(new Set())
const pageRetryCounts = ref<Record<number, number>>({})
const pageRetryTimers = new Map<number, ReturnType<typeof setTimeout>>()
const webtoonRetryCounts = reactive(new Map<string, number>())
const webtoonFailedKeys = reactive(new Set<string>())
const webtoonRetryTimers = new Map<string, ReturnType<typeof setTimeout>>()

const isStageLoading = computed(() => initializingChapter.value || readerStore.loading || preparingChapter.value)
const isCurrentSpreadLoading = computed(() => {
  if (isWebtoonMode.value || orderedVisiblePages.value.length === 0) return false
  return orderedVisiblePages.value.some((p) => !loadedPages.value.has(p) && !failedPages.value.has(p))
})
const failedVisiblePages = computed(() => {
  if (isWebtoonMode.value) return []
  return orderedVisiblePages.value.filter((p) => failedPages.value.has(p))
})

const routeChapterId = computed<number | null>(() => {
  const num = Number(route.params.chapterId)
  return Number.isFinite(num) ? num : null
})
const chapterId = computed(() => readerStore.currentChapter?.id ?? routeChapterId.value)

const sliderDraft = ref<number | null>(null)
const sliderPage = computed(() => sliderDraft.value ?? readerStore.currentPage)
const thumbnailStripOpen = ref(false)
const thumbnailPage = ref(1)
const thumbnailToggle = ref<HTMLButtonElement | null>(null)

const readingListIdQuery = computed<number | null>(() => {
  const raw = Number(route.query.readingListId)
  return Number.isFinite(raw) && raw > 0 ? raw : null
})

const seriesId = computed<number | null>(() => readerStore.currentChapter?.seriesId ?? null)
const currentPageRef = computed(() => readerStore.currentPage)
const totalPagesRef = computed(() => readerStore.totalPages)
const webtoonImageSizes = reactive(new Map<string, { width: number; height: number }>())
const webtoonMetadataReady = reactive(new Set<number>())
const webtoonMetadataRequests = new Map<number, Promise<void>>()
const webtoonChapters = computed(() => {
  const current = readerStore.currentChapter
  if (!current) return []
  const list = readerStore.readingListDetail?.items.map(item => item.chapter)
  const chapters = list?.some(chapter => chapter.id === current.id) ? list : readerStore.seriesChapters
  const index = chapters.findIndex(chapter => chapter.id === current.id)
  if (index < 0) return [current]

  const window = [current]
  for (const direction of [-1, 1]) {
    for (let distance = 1; distance <= 2; distance += 1) {
      const neighbor = chapters[index + distance * direction]
      if (neighbor?.seriesId !== current.seriesId) break
      if (direction < 0) window.unshift(neighbor)
      else window.push(neighbor)
    }
  }
  return window
})
const webtoonChapterIds = computed(() => webtoonChapters.value.map(chapter => chapter.id))
const displayedWebtoonChapters = computed(() => {
  const chapters = webtoonChapters.value
  const current = chapters.findIndex(chapter => chapter.id === chapterId.value)
  if (current < 0) return []

  // Add each neighboring section once its page sizes are available, without leaving gaps in the episode order.
  let first = current
  let last = current
  while (first > 0 && webtoonMetadataReady.has(chapters[first - 1].id)) first -= 1
  while (last + 1 < chapters.length && webtoonMetadataReady.has(chapters[last + 1].id)) last += 1
  return chapters.slice(first, last + 1)
})
const displayedWebtoonChapterIds = computed(() => displayedWebtoonChapters.value.map(chapter => chapter.id))
const RESUME_PROMPT_DURATION_MS = 10_000
const pendingNextChapterPrompt = ref(false)
const resumePrompt = ref<{ savedPage: number; totalPages: number } | null>(null)
const resumePromptPercent = ref(100)
let resumePromptTimer: ReturnType<typeof setInterval> | null = null

const chapterBookmarks = ref<PageBookmark[]>([])
const currentPageBookmark = computed(
  () => chapterBookmarks.value.find((b) => b.pageNumber === readerStore.currentPage) ?? null,
)

// Mobile Touch Swipe & Pinch Zoom state
const zoomScale = ref(1)
const panX = ref(0)
const panY = ref(0)
let touchStartX = 0
let touchStartY = 0
let touchStartTime = 0
let initialPinchDistance = 0
let initialPinchScale = 1
let lastPanX = 0
let lastPanY = 0
let isPinching = false

function resetZoom(): void {
  zoomScale.value = 1
  panX.value = 0
  panY.value = 0
}

function getTouchDistance(touches: TouchList): number {
  const dx = touches[0].clientX - touches[1].clientX
  const dy = touches[0].clientY - touches[1].clientY
  return Math.hypot(dx, dy)
}

function handleStageTouchStart(event: TouchEvent): void {
  if (event.touches.length === 2) {
    isPinching = true
    initialPinchDistance = getTouchDistance(event.touches)
    initialPinchScale = zoomScale.value
    return
  }
  if (event.touches.length === 1) {
    isPinching = false
    touchStartX = event.touches[0].clientX
    touchStartY = event.touches[0].clientY
    touchStartTime = Date.now()
    lastPanX = panX.value
    lastPanY = panY.value
  }
}

function handleStageTouchMove(event: TouchEvent): void {
  if (event.touches.length === 2 && initialPinchDistance > 0) {
    event.preventDefault()
    const currentDistance = getTouchDistance(event.touches)
    const nextScale = Math.min(3, Math.max(1, initialPinchScale * (currentDistance / initialPinchDistance)))
    zoomScale.value = nextScale
    if (nextScale <= 1.02) {
      panX.value = 0
      panY.value = 0
    }
    return
  }
  if (event.touches.length === 1 && !isPinching && zoomScale.value > 1.05) {
    event.preventDefault()
    panX.value = lastPanX + (event.touches[0].clientX - touchStartX)
    panY.value = lastPanY + (event.touches[0].clientY - touchStartY)
  }
}

function handleStageTouchEnd(event: TouchEvent): void {
  if (isPinching) {
    if (event.touches.length < 2) {
      isPinching = false
      if (zoomScale.value <= 1.05) {
        resetZoom()
      }
    }
    return
  }
  if (zoomScale.value > 1.05 || event.changedTouches.length !== 1) return
  const dx = event.changedTouches[0].clientX - touchStartX
  const dy = event.changedTouches[0].clientY - touchStartY
  const elapsed = Date.now() - touchStartTime
  if (elapsed < 600 && Math.abs(dx) > 48 && Math.abs(dx) > Math.abs(dy) * 1.4) {
    stepBySide(dx > 0 ? 'left' : 'right')
  }
}

function handleStageDoubleClick(): void {
  if (zoomScale.value > 1.05) {
    resetZoom()
  } else {
    zoomScale.value = 2
  }
}

async function handleToggleBookmark(): Promise<void> {
  const targetId = chapterId.value
  if (!targetId) return
  const page = readerStore.currentPage
  try {
    const existing = currentPageBookmark.value
    if (existing) {
      await deleteBookmark(existing.id)
      if (targetId !== chapterId.value) return
      chapterBookmarks.value = chapterBookmarks.value.filter((b) => b.id !== existing.id)
      showToast(`${page}페이지 북마크를 해제했습니다.`)
    } else {
      const created = await upsertBookmark(targetId, page)
      if (targetId !== chapterId.value) return
      chapterBookmarks.value = [...chapterBookmarks.value, created]
      showToast(`${page}페이지를 북마크했습니다.`)
    }
  } catch {
    showToast('북마크 처리에 실패했습니다.')
  }
}

const isReaderActive = ref(true)
const isPopupOpen = computed(() => readerStore.settingsPopupOpen || thumbnailStripOpen.value)
const isDrawerOpen = computed(() => readerStore.chapterDrawerOpen)

function showToast(message: string): void {
  toastMessage.value = message
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toastMessage.value = null
  }, 2600)
}

function scheduleProgressSave(): void {
  if (progressSaveTimer) clearTimeout(progressSaveTimer)
  progressSaveTimer = setTimeout(() => {
    progressSaveTimer = null
    const webtoon = webtoonViewport.value !== null
    void readerStore.saveProgress(webtoon, webtoon)
  }, 450)
}

const {
  viewport: webtoonViewport,
  handleScroll: handleWebtoonScroll,
  flushScroll: flushWebtoonScroll,
  scrollToPage: scrollToWebtoonPage,
  cancelAlignment: cancelWebtoonAlignment,
} = useWebtoonPosition(
  chapterId,
  currentPageRef,
  displayedWebtoonChapterIds,
  updateWebtoonPosition,
)

function updateWebtoonPosition(position: { chapterId: number; page: number }): void {
  if (position.chapterId !== chapterId.value) {
    const chapters = displayedWebtoonChapters.value
    const nextIndex = chapters.findIndex(chapter => chapter.id === position.chapterId)
    if (nextIndex < 0 || initializingChapter.value || movingChapter.value) return
    const currentIndex = chapters.findIndex(chapter => chapter.id === chapterId.value)
    if (nextIndex > currentIndex) readerStore.setCurrentPage(readerStore.totalPages)
    void saveVisibleProgress(true)
    readerStore.showWebtoonChapter(chapters[nextIndex], position.page)

    sliderDraft.value = null
    closeThumbnailStrip()
    dismissResumePrompt()
    chapterBookmarks.value = []
    void getBookmarks(position.chapterId).then(bookmarks => {
      if (chapterId.value === position.chapterId) chapterBookmarks.value = bookmarks
    }).catch(() => {})

    webtoonRouteUpdate = position.chapterId
    void replaceChapterRoute(position.chapterId)
  } else {
    readerStore.setCurrentPage(position.page)
  }
  scheduleProgressSave()
}

function saveVisibleProgress(keepalive = false): Promise<void> {
  flushWebtoonScroll()
  if (progressSaveTimer !== null) {
    clearTimeout(progressSaveTimer)
    progressSaveTimer = null
  }
  return readerStore.saveProgress(keepalive, webtoonViewport.value !== null)
}

function saveProgressOnPageHide(): void {
  if (webtoonViewport.value) {
    flushWebtoonScroll()
  }
  if (progressSaveTimer !== null) {
    void saveVisibleProgress(true)
  }
}

function handleVisibilityChange(): void {
  if (document.visibilityState === 'hidden') saveProgressOnPageHide()
}

const {
  settings,
  sources,
  saving: savingSettings,
  settingSummaryBadge,
  loadResolvedSettings,
  updateField,
  resetField,
} = useReaderSettings({
  seriesId,
  chapterId,
  onSaved: (_key, scope) => {
    const label = scope === 'CHAPTER' ? '이 권에만 저장됨' : '시리즈 설정 저장됨'
    showToast(label)
  },
  onError: (msg) => showToast(msg),
})

const {
  isWebtoonMode,
  orderedVisiblePages,
  pageIndicatorText,
  jumpToPage,
  stepPage,
  stepBySide,
} = useReaderNavigation({
  currentPage: currentPageRef,
  totalPages: totalPagesRef,
  settings,
  onPageChange: (page) => {
    readerStore.setCurrentPage(page)
    if (isWebtoonMode.value && chapterId.value !== null) {
      activateWebtoonPagesAround(chapterId.value, page, readerStore.totalPages)
      void nextTick(() => scrollToWebtoonPage(page))
    } else {
      scrollToWebtoonPage(page)
    }
    scheduleProgressSave()
  },
  onBoundary: (boundary) => {
    if (boundary === 'next-chapter') {
      if (readerStore.nextChapter) {
        void moveToChapter(readerStore.nextChapter)
      } else {
        showToast('마지막 권의 마지막 페이지입니다.')
      }
    } else if (boundary === 'prev-chapter') {
      if (readerStore.prevChapter) {
        void moveToChapter(readerStore.prevChapter)
      } else {
        showToast('첫 번째 페이지입니다.')
      }
    }
  },
})

useReaderPreload({
  chapterId,
  currentPage: currentPageRef,
  totalPages: totalPagesRef,
  getPageUrl: getChapterPageImageUrl,
  shouldPreloadPageImages: () => !isWebtoonMode.value && !isStageLoading.value,
  onPrefetchNextChapter: async () => {
    const next = readerStore.nextChapter
    if (!next) return
    clearPrefetchHideTimer()
    prefetchPolling.reset()

    try {
      const initial = await getChapterDownloadStatus(next.id).catch(() => null)
      if (initial?.status === 'READY') {
        prefetchLineVisible.value = false
        return
      }

      if (initial && (initial.status === 'DOWNLOADING' || initial.status === 'DECRYPTING')) {
        prefetchPolling.adoptStatus(initial)
      }
      prefetchLineVisible.value = true

      await readerStore.prefetchNextChapter()
      prefetchPolling.start(next.id, {
        intervalMs: 400,
        immediate: true,
        onUpdate: (res) => {
          if (res.status === 'DOWNLOADING' || res.status === 'DECRYPTING') {
            prefetchLineVisible.value = true
          }
        },
        onSettled: (res) => {
          if (res.status === 'READY') {
            prefetchLineVisible.value = true
            showToast(`다음 권(${next.title}) 사전 캐싱 완료`)
            hidePrefetchLineAfterDelay()
          } else {
            prefetchLineVisible.value = false
          }
        },
      })
    } catch (error) {
      prefetchPolling.stop()
      prefetchLineVisible.value = false
      throw error
    }
  },
})

const { handleStageZone } = useReaderInput({
  isActive: isReaderActive,
  isPopupOpen,
  isDrawerOpen,
  onStepSide: (side) => stepBySide(side),
  onSpacePress: (shiftKey) => {
    if (isWebtoonMode.value) {
      const viewport = webtoonViewport.value
      if (!viewport) return
      cancelWebtoonAlignment()
      const step = Math.max(200, Math.round(viewport.clientHeight * 0.85))
      viewport.scrollBy({ top: shiftKey ? -step : step, behavior: 'smooth' })
      return
    }
    stepPage(shiftKey ? -1 : 1)
  },
  onToggleChrome: () => readerStore.toggleChrome(),
  onClosePopup: () => {
    if (thumbnailStripOpen.value) {
      closeThumbnailStrip(true)
    } else {
      readerStore.settingsPopupOpen = false
    }
  },
  onCloseDrawer: () => {
    readerStore.chapterDrawerOpen = false
  },
  onExitReader: () => handleExitReader(),
})

function clearPrefetchHideTimer(): void {
  if (prefetchHideTimer) {
    clearTimeout(prefetchHideTimer)
    prefetchHideTimer = null
  }
}

function hidePrefetchLineAfterDelay(): void {
  clearPrefetchHideTimer()
  prefetchHideTimer = setTimeout(() => {
    prefetchLineVisible.value = false
    prefetchPolling.reset()
  }, 800)
}

const downloadStatus = computed(() => chapterDownloadPolling.status.value)

const isDownloadProgressActive = computed(() => {
  const s = downloadStatus.value?.status
  return s === 'DOWNLOADING' || s === 'DECRYPTING' || s === 'READY' || s === 'FAILED'
})

const downloadStageLabel = computed(() => {
  switch (downloadStatus.value?.status) {
    case 'DOWNLOADING':
      return 'Google Drive에서 다운로드 중...'
    case 'DECRYPTING':
      return '암호화 해제 중...'
    case 'READY':
      return '페이지 준비 중...'
    case 'FAILED':
      return downloadStatus.value?.message || '다운로드에 실패했습니다.'
    default:
      return '페이지를 불러오는 중...'
  }
})

const downloadPercent = computed(() => {
  const s = downloadStatus.value
  if (!s) return 0
  if (s.status === 'READY') return 100
  if (s.status === 'DECRYPTING') return Math.max(95, Math.min(99, Math.round(s.percent)))
  return Math.min(100, Math.max(0, Math.round(s.percent)))
})

const downloadSizeText = computed(() => {
  const s = downloadStatus.value
  if (!s || s.totalBytes <= 0) return null
  const downloadedMb = (s.downloadedBytes / (1024 * 1024)).toFixed(1)
  const totalMb = (s.totalBytes / (1024 * 1024)).toFixed(1)
  return `${downloadedMb} / ${totalMb} MB`
})

const downloadSpeedText = computed(() => {
  const bps = downloadStatus.value?.bytesPerSecond ?? 0
  if (bps <= 0 || downloadStatus.value?.status !== 'DOWNLOADING') return null
  if (bps >= 1024 * 1024) {
    return `${(bps / (1024 * 1024)).toFixed(1)} MB/s`
  }
  return `${Math.round(bps / 1024)} KB/s`
})

const prefetchPercent = computed(() => {
  const s = prefetchPolling.status.value
  if (!s) return 0
  if (s.status === 'READY') return 100
  if (s.status === 'DECRYPTING') return Math.max(98, Math.round(s.percent))
  return Math.min(100, Math.max(0, Math.round(s.percent)))
})

const isPrefetchDecrypting = computed(() => prefetchPolling.status.value?.status === 'DECRYPTING')

const pageAnimClass = computed(() => {
  if (settings.value.pageEffect === 'slide') return 'page-slide'
  if (settings.value.pageEffect === 'fade') return 'page-fade'
  return ''
})

const webtoonVisibleImageKeys = reactive(new Set<string>())
let webtoonImageObserver: IntersectionObserver | null = null

function activateWebtoonPagesAround(targetChapterId: number, centerPage: number, total: number): void {
  if (total <= 0) return
  const start = Math.max(1, centerPage - 1)
  const end = Math.min(total, centerPage + 3)
  for (let p = start; p <= end; p += 1) {
    webtoonVisibleImageKeys.add(`${targetChapterId}-${p}`)
  }
}

function setupWebtoonImageObserver(): void {
  webtoonImageObserver?.disconnect()
  webtoonImageObserver = null
  const root = webtoonViewport.value
  if (!root || typeof IntersectionObserver === 'undefined') return

  webtoonImageObserver = new IntersectionObserver(
    (entries, observer) => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue
        const el = entry.target as HTMLElement
        const chId = el.dataset.webtoonChapter
        const pageNum = el.dataset.webtoonPage
        if (chId && pageNum) {
          webtoonVisibleImageKeys.add(`${chId}-${pageNum}`)
        }
        observer.unobserve(el)
      }
    },
    {
      root,
      rootMargin: '500px 0px 1000px 0px',
      threshold: 0,
    },
  )

  const images = root.querySelectorAll<HTMLElement>('img[data-webtoon-page]')
  images.forEach((img) => {
    const chId = img.dataset.webtoonChapter
    const pageNum = img.dataset.webtoonPage
    if (chId && pageNum && !webtoonVisibleImageKeys.has(`${chId}-${pageNum}`)) {
      webtoonImageObserver?.observe(img)
    }
  })
}

function evictStaleWebtoonChapters(displayedIds: number[]): void {
  const displayedSet = new Set(displayedIds)
  const keepSizeSet = new Set([...displayedIds, ...webtoonChapterIds.value])

  for (const key of Array.from(webtoonVisibleImageKeys)) {
    const chId = Number(key.slice(0, key.indexOf('-')))
    if (!displayedSet.has(chId)) {
      webtoonVisibleImageKeys.delete(key)
    }
  }

  for (const key of Array.from(webtoonImageSizes.keys())) {
    const chId = Number(key.slice(0, key.indexOf('-')))
    if (!keepSizeSet.has(chId)) {
      webtoonImageSizes.delete(key)
    }
  }

  for (const chId of Array.from(webtoonMetadataReady)) {
    if (!keepSizeSet.has(chId)) {
      webtoonMetadataReady.delete(chId)
    }
  }

  for (const key of Array.from(webtoonFailedKeys)) {
    const chId = Number(key.slice(0, key.indexOf('-')))
    if (!displayedSet.has(chId)) {
      webtoonFailedKeys.delete(key)
    }
  }

  for (const key of Array.from(webtoonRetryCounts.keys())) {
    const chId = Number(key.slice(0, key.indexOf('-')))
    if (!displayedSet.has(chId)) {
      webtoonRetryCounts.delete(key)
    }
  }
}

watch(
  [webtoonViewport, () => displayedWebtoonChapterIds.value.join(',')],
  async () => {
    if (!isWebtoonMode.value) return
    evictStaleWebtoonChapters(displayedWebtoonChapterIds.value)
    if (chapterId.value !== null) {
      activateWebtoonPagesAround(chapterId.value, readerStore.currentPage, readerStore.totalPages)
    }
    await nextTick()
    setupWebtoonImageObserver()
  },
  { flush: 'post' },
)

watch([chapterId, currentPageRef], ([chId, page]) => {
  if (!isWebtoonMode.value || chId === null) return
  activateWebtoonPagesAround(chId, page, readerStore.totalPages)
})

function rememberWebtoonMetadata(targetChapterId: number, pages: ChapterPage[]): void {
  for (const page of pages) {
    if (page.width > 0 && page.height > 0) {
      webtoonImageSizes.set(`${page.chapterId}-${page.pageNumber}`, { width: page.width, height: page.height })
    }
  }
  webtoonMetadataReady.add(targetChapterId)
}

function loadWebtoonMetadata(targetChapterId: number): Promise<void> {
  if (webtoonMetadataReady.has(targetChapterId)) return Promise.resolve()
  const pending = webtoonMetadataRequests.get(targetChapterId)
  if (pending) return pending

  const request = getChapterPages(targetChapterId)
    .then(pages => rememberWebtoonMetadata(targetChapterId, pages))
    .catch(() => {
      // A metadata failure can use the same placeholders as pages with no stored dimensions.
      webtoonMetadataReady.add(targetChapterId)
    })
    .finally(() => webtoonMetadataRequests.delete(targetChapterId))
  webtoonMetadataRequests.set(targetChapterId, request)
  return request
}

watch(
  [isWebtoonMode, () => webtoonChapterIds.value.join(',')],
  ([webtoon]) => {
    if (webtoon && !initializingChapter.value) {
      void Promise.all(webtoonChapterIds.value.map(loadWebtoonMetadata))
    }
  },
)

function sizeWebtoonImage(event: Event, chapter: number, page: number): void {
  const image = event.currentTarget as HTMLImageElement
  const key = `${chapter}-${page}`
  if (image.naturalWidth > 0 && !webtoonImageSizes.has(key)) {
    webtoonImageSizes.set(key, { width: image.naturalWidth, height: image.naturalHeight })
  }
}

const readerTitle = computed(() => {
  const sTitle = readerStore.currentSeries?.title
  const cTitle = readerStore.currentChapter?.title ?? `챕터 #${chapterId.value ?? ''}`
  return sTitle ? `${sTitle} — ${cTitle}` : cTitle
})

const drawerChapters = computed<Chapter[]>(() => {
  if (readerStore.readingListDetail) {
    return readerStore.readingListDetail.items.map((it) => ({
      ...it.chapter,
      title: `${it.seriesTitle} — ${it.chapter.title}`,
      progress: it.chapter.progress ?? it.progress,
    }))
  }
  return readerStore.seriesChapters
})

const chapterFirstPageMap = computed<Record<number, boolean>>(() => {
  const map: Record<number, boolean> = {}
  for (const ch of drawerChapters.value) {
    if (typeof ch.firstPageSingle === 'boolean') {
      map[ch.id] = ch.firstPageSingle
    }
  }
  if (chapterId.value !== null) {
    map[chapterId.value] = settings.value.firstPageSingle
  }
  return map
})

function clearResumePromptTimer(): void {
  if (resumePromptTimer) {
    clearInterval(resumePromptTimer)
    resumePromptTimer = null
  }
}

function dismissResumePrompt(): void {
  clearResumePromptTimer()
  resumePrompt.value = null
  resumePromptPercent.value = 100
}

function openResumePrompt(savedPage: number, totalPages: number): void {
  clearResumePromptTimer()
  resumePrompt.value = { savedPage, totalPages }
  resumePromptPercent.value = 100
  const startedAt = Date.now()
  resumePromptTimer = setInterval(() => {
    const elapsed = Date.now() - startedAt
    const remaining = Math.max(0, RESUME_PROMPT_DURATION_MS - elapsed)
    resumePromptPercent.value = (remaining / RESUME_PROMPT_DURATION_MS) * 100
    if (remaining <= 0) {
      dismissResumePrompt()
    }
  }, 100)
}

function startFromBeginning(): void {
  jumpToPage(1)
  dismissResumePrompt()
}

function continueFromSaved(): void {
  dismissResumePrompt()
}

function replaceChapterRoute(targetId: number) {
  return router.replace({
    path: `/reader/${targetId}`,
    query: readingListIdQuery.value ? { readingListId: String(readingListIdQuery.value) } : undefined,
  })
}

async function moveToChapter(chapter: Chapter): Promise<void> {
  const fromId = chapterId.value
  if (movingChapter.value || initializingChapter.value || fromId === chapter.id) return
  movingChapter.value = true
  try {
    await saveVisibleProgress()
    if (!isReaderActive.value || chapterId.value !== fromId) return
    pendingNextChapterPrompt.value = readerStore.nextChapter?.id === chapter.id
    readerStore.chapterDrawerOpen = false
    await replaceChapterRoute(chapter.id)
  } finally {
    movingChapter.value = false
  }
}

function handleExitReader(): void {
  if (readerStore.currentSeries) {
    void router.push(`/series/${readerStore.currentSeries.id}`)
  } else {
    void router.push('/')
  }
}

async function reloadLatestProgress(): Promise<void> {
  if (!readerStore.progressConflict || initializingChapter.value) return
  if (route.query.page !== undefined) {
    await router.replace({ query: { ...route.query, page: undefined } })
  }
  await initializeChapter()
}

async function handleSetCover(): Promise<void> {
  try {
    await readerStore.setCurrentPageAsCover()
    showToast(`${readerStore.currentPage}페이지를 표지로 지정했습니다.`)
  } catch {
    showToast('표지 지정에 실패했습니다.')
  }
}

function handleUpdateSetting(
  key: ReaderSettingKey,
  value: ResolvedReaderSettings[ReaderSettingKey],
): void {
  void updateField(key, value)
}

function handleSliderInput(event: Event): void {
  sliderDraft.value = (event.target as HTMLInputElement).valueAsNumber
}

function commitSliderPage(event: Event): void {
  jumpToPage((event.target as HTMLInputElement).valueAsNumber)
  sliderDraft.value = null
}

function toggleThumbnailStrip(): void {
  if (thumbnailStripOpen.value) {
    closeThumbnailStrip(true)
    return
  }
  flushWebtoonScroll()
  thumbnailPage.value = readerStore.currentPage
  thumbnailStripOpen.value = true
}

function closeThumbnailStrip(restoreFocus = false): void {
  if (!thumbnailStripOpen.value) return
  thumbnailStripOpen.value = false
  if (restoreFocus) void nextTick(() => thumbnailToggle.value?.focus({ preventScroll: true }))
}

function selectThumbnail(page: number): void {
  jumpToPage(page)
  closeThumbnailStrip(true)
}

function handlePagedStageClick(zone: StageZone): void {
  if (thumbnailStripOpen.value) {
    closeThumbnailStrip()
    return
  }
  if (zoomScale.value > 1.05) {
    return
  }
  handleStageZone(zone)
}

function handleWebtoonStageClick(): void {
  if (thumbnailStripOpen.value) closeThumbnailStrip()
  else readerStore.toggleChrome()
}

function clearPageRetryTimers(): void {
  for (const timer of pageRetryTimers.values()) {
    clearTimeout(timer)
  }
  pageRetryTimers.clear()
}

function clearWebtoonRetryTimers(): void {
  for (const timer of webtoonRetryTimers.values()) {
    clearTimeout(timer)
  }
  webtoonRetryTimers.clear()
}

function markPageLoaded(pageNum: number): void {
  const existing = pageRetryTimers.get(pageNum)
  if (existing) {
    clearTimeout(existing)
    pageRetryTimers.delete(pageNum)
  }
  if (failedPages.value.has(pageNum)) {
    const nextFailed = new Set(failedPages.value)
    nextFailed.delete(pageNum)
    failedPages.value = nextFailed
  }
  if (!loadedPages.value.has(pageNum)) {
    const next = new Set(loadedPages.value)
    next.add(pageNum)
    loadedPages.value = next
  }
}

function handlePageImageError(pageNum: number): void {
  const count = pageRetryCounts.value[pageNum] ?? 0
  if (count >= 2) {
    if (!failedPages.value.has(pageNum)) {
      const next = new Set(failedPages.value)
      next.add(pageNum)
      failedPages.value = next
    }
    return
  }
  const existing = pageRetryTimers.get(pageNum)
  if (existing) clearTimeout(existing)
  const targetChapterId = chapterId.value
  const timer = setTimeout(() => {
    pageRetryTimers.delete(pageNum)
    if (chapterId.value !== targetChapterId) return
    pageRetryCounts.value = { ...pageRetryCounts.value, [pageNum]: count + 1 }
  }, 300)
  pageRetryTimers.set(pageNum, timer)
}

function retryPageImage(pageNum: number): void {
  const existing = pageRetryTimers.get(pageNum)
  if (existing) {
    clearTimeout(existing)
    pageRetryTimers.delete(pageNum)
  }
  if (failedPages.value.has(pageNum)) {
    const nextFailed = new Set(failedPages.value)
    nextFailed.delete(pageNum)
    failedPages.value = nextFailed
  }
  if (loadedPages.value.has(pageNum)) {
    const nextLoaded = new Set(loadedPages.value)
    nextLoaded.delete(pageNum)
    loadedPages.value = nextLoaded
  }
  const nextCount = (pageRetryCounts.value[pageNum] ?? 0) + 1
  pageRetryCounts.value = { ...pageRetryCounts.value, [pageNum]: nextCount }
}

function getPagedImageSrc(pageNum: number): string {
  if (!chapterId.value) return ''
  const base = getChapterPageImageUrl(chapterId.value, pageNum)
  const retry = pageRetryCounts.value[pageNum] ?? 0
  return retry > 0 ? `${base}?retry=${retry}` : base
}

function getWebtoonImageSrc(targetChapterId: number, page: number): string | undefined {
  const key = `${targetChapterId}-${page}`
  if (!webtoonVisibleImageKeys.has(key)) return undefined
  const base = getChapterPageImageUrl(targetChapterId, page)
  const retry = webtoonRetryCounts.get(key) ?? 0
  return retry > 0 ? `${base}?retry=${retry}` : base
}

function handleWebtoonImageLoad(event: Event, targetChapterId: number, page: number): void {
  const key = `${targetChapterId}-${page}`
  const existing = webtoonRetryTimers.get(key)
  if (existing) {
    clearTimeout(existing)
    webtoonRetryTimers.delete(key)
  }
  webtoonFailedKeys.delete(key)
  sizeWebtoonImage(event, targetChapterId, page)
}

function handleWebtoonImageError(targetChapterId: number, page: number): void {
  const key = `${targetChapterId}-${page}`
  if (!webtoonVisibleImageKeys.has(key)) return
  const count = webtoonRetryCounts.get(key) ?? 0
  if (count >= 2) {
    webtoonFailedKeys.add(key)
    return
  }
  const existing = webtoonRetryTimers.get(key)
  if (existing) clearTimeout(existing)
  const timer = setTimeout(() => {
    webtoonRetryTimers.delete(key)
    webtoonRetryCounts.set(key, count + 1)
  }, 300)
  webtoonRetryTimers.set(key, timer)
}

function retryWebtoonImage(targetChapterId: number, page: number): void {
  const key = `${targetChapterId}-${page}`
  const existing = webtoonRetryTimers.get(key)
  if (existing) {
    clearTimeout(existing)
    webtoonRetryTimers.delete(key)
  }
  webtoonFailedKeys.delete(key)
  webtoonVisibleImageKeys.add(key)
  webtoonRetryCounts.set(key, (webtoonRetryCounts.get(key) ?? 0) + 1)
}

async function waitUntilChapterReady(targetId: number, signal: AbortSignal): Promise<void> {
  let initialStatus: string | null = null
  try {
    const initial = await getChapterDownloadStatus(targetId)
    if (signal.aborted) return
    initialStatus = initial.status
    if (initial.status === 'READY') {
      preparingChapter.value = false
      return
    }
    if (initial.status === 'DOWNLOADING' || initial.status === 'DECRYPTING') {
      chapterDownloadPolling.adoptStatus(initial)
    }
  } catch {
    // 상태 조회 실패 시 바로 진행
    if (!signal.aborted) preparingChapter.value = false
    return
  }

  preparingChapter.value = true
  if (initialStatus !== 'DOWNLOADING' && initialStatus !== 'DECRYPTING') {
    chapterDownloadPolling.adoptStatus({
      chapterId: targetId,
      status: 'DOWNLOADING',
      downloadedBytes: 0,
      totalBytes: readerStore.currentChapter?.id === targetId ? (readerStore.currentChapter.fileSize ?? 0) : 0,
      percent: 0,
      bytesPerSecond: 0,
      message: '다운로드를 시작합니다...',
    })
    try {
      await prefetchChapter(targetId)
    } catch {
      // 이미 진행 중이거나 202가 아닌 경우에도 폴링으로 확인
    }
  }

  if (signal.aborted) return
  await new Promise<void>((resolve) => {
    const finish = () => {
      clearTimeout(safetyTimer)
      signal.removeEventListener('abort', finish)
      chapterDownloadPolling.stop()
      resolve()
    }
    const safetyTimer = setTimeout(finish, 180_000)
    signal.addEventListener('abort', finish, { once: true })
    chapterDownloadPolling.start(targetId, {
      intervalMs: 250,
      immediate: true,
      onSettled: (res) => {
        if (res.status === 'FAILED') {
          showToast(res.message || '다운로드/복호화에 실패했습니다.')
        }
        finish()
      },
    })
  })
  if (!signal.aborted) preparingChapter.value = false
}

async function initializeChapter(preserveAdoptedProgress = false): Promise<void> {
  const targetId = routeChapterId.value
  if (targetId === null) return
  chapterInitialization?.abort()
  const initialization = new AbortController()
  chapterInitialization = initialization
  const signal = initialization.signal
  initializingChapter.value = true
  clearPageRetryTimers()
  clearWebtoonRetryTimers()
  loadedPages.value = new Set()
  failedPages.value = new Set()
  pageRetryCounts.value = {}
  if (!preserveAdoptedProgress) {
    preparingChapter.value = false
    chapterDownloadPolling.reset()
  }

  try {
    const [, , , bookmarks] = await Promise.all([
      readerStore.loadChapter(targetId),
      readerStore.loadReadingListContext(readingListIdQuery.value),
      loadResolvedSettings(targetId),
      getBookmarks(targetId).catch(() => []),
    ])
    if (signal.aborted) return
    chapterBookmarks.value = bookmarks

    const queryPage = Number(route.query.page)
    if (Number.isFinite(queryPage) && queryPage >= 1) {
      jumpToPage(queryPage)
    }

    if (readerStore.currentChapter) {
      if (isWebtoonMode.value) rememberWebtoonMetadata(targetId, readerStore.pages)
      await Promise.all([
        waitUntilChapterReady(targetId, signal),
        isWebtoonMode.value ? Promise.all(webtoonChapterIds.value.map(loadWebtoonMetadata)) : undefined,
      ])
    }
    if (signal.aborted) return

    const shouldPrompt = pendingNextChapterPrompt.value
    pendingNextChapterPrompt.value = false
    const savedPage = readerStore.currentChapter?.progress?.currentPage ?? 1
    if (shouldPrompt && savedPage > 1) {
      openResumePrompt(savedPage, readerStore.totalPages)
    }
  } finally {
    if (!signal.aborted) {
      chapterInitialization = null
      initializingChapter.value = false
      preparingChapter.value = false
      chapterDownloadPolling.stop()
    }
  }
}

async function ensureWebtoonChapterDownloadOverlay(targetId: number): Promise<void> {
  const seq = ++webtoonDownloadRequestSeq
  const prefetched = prefetchPolling.status.value
  const carryingPrefetch =
    prefetched !== null &&
    prefetched.chapterId === targetId &&
    (prefetched.status === 'DOWNLOADING' || prefetched.status === 'DECRYPTING')

  if (carryingPrefetch && prefetched) {
    prefetchPolling.reset()
    prefetchLineVisible.value = false
    chapterDownloadPolling.adoptStatus(prefetched)
    webtoonDownloadOverlayVisible.value = true
  }

  let initialStatus: string | null = null
  try {
    const initial = await getChapterDownloadStatus(targetId)
    if (seq !== webtoonDownloadRequestSeq) return
    initialStatus = initial.status
    if (initial.status === 'READY') {
      webtoonDownloadOverlayVisible.value = false
      return
    }
    if (initial.status === 'DOWNLOADING' || initial.status === 'DECRYPTING') {
      chapterDownloadPolling.adoptStatus(initial)
    }
  } catch {
    if (seq === webtoonDownloadRequestSeq) {
      webtoonDownloadOverlayVisible.value = false
    }
    return
  }

  webtoonDownloadOverlayVisible.value = true
  if (initialStatus !== 'DOWNLOADING' && initialStatus !== 'DECRYPTING') {
    const targetChapter = webtoonChapters.value.find((ch) => ch.id === targetId)
    chapterDownloadPolling.adoptStatus({
      chapterId: targetId,
      status: 'DOWNLOADING',
      downloadedBytes: 0,
      totalBytes: targetChapter?.fileSize ?? 0,
      percent: 0,
      bytesPerSecond: 0,
      message: '다운로드를 시작합니다...',
    })
    try {
      await prefetchChapter(targetId)
    } catch {
      // 이미 진행 중이거나 202가 아닌 경우에도 폴링으로 확인
    }
  }

  if (seq !== webtoonDownloadRequestSeq) return
  chapterDownloadPolling.start(targetId, {
    intervalMs: 250,
    immediate: true,
    onSettled: (res) => {
      if (seq !== webtoonDownloadRequestSeq) return
      webtoonDownloadOverlayVisible.value = false
      if (res.status === 'FAILED') {
        showToast(res.message || '다운로드/복호화에 실패했습니다.')
      }
    },
  })
}

watch(routeChapterId, (newId, previousId) => {
  const isWebtoonScroll = newId !== null && newId === webtoonRouteUpdate && newId === chapterId.value
  webtoonRouteUpdate = null
  if (isWebtoonScroll) {
    void ensureWebtoonChapterDownloadOverlay(newId)
    return
  }
  webtoonDownloadRequestSeq += 1
  webtoonDownloadOverlayVisible.value = false
  clearPageRetryTimers()
  clearWebtoonRetryTimers()
  if (readerStore.currentChapter?.id === previousId) {
    flushWebtoonScroll()
    if (progressSaveTimer !== null) void saveVisibleProgress()
  }
  sliderDraft.value = null
  closeThumbnailStrip()
  resetZoom()
  dismissResumePrompt()
  clearPrefetchHideTimer()
  const prefetched = prefetchPolling.status.value
  const carryingPrefetch =
    newId !== null &&
    prefetched !== null &&
    prefetched.chapterId === newId &&
    (prefetched.status === 'DOWNLOADING' || prefetched.status === 'DECRYPTING')
  prefetchPolling.reset()
  prefetchLineVisible.value = false
  if (carryingPrefetch && prefetched) {
    chapterDownloadPolling.adoptStatus(prefetched)
    preparingChapter.value = true
  }
  void initializeChapter(carryingPrefetch)
})

watch(readingListIdQuery, (newListId) => {
  void readerStore.loadReadingListContext(newListId)
})

watch(currentPageRef, (page) => {
  if (thumbnailStripOpen.value) thumbnailPage.value = page
})

const CHROME_AUTO_HIDE_MS = 3500
let chromeAutoHideTimer: ReturnType<typeof setTimeout> | null = null
let isPointerOverChrome = false

function clearChromeAutoHideTimer(): void {
  if (chromeAutoHideTimer) {
    clearTimeout(chromeAutoHideTimer)
    chromeAutoHideTimer = null
  }
}

function scheduleChromeAutoHide(): void {
  clearChromeAutoHideTimer()
  if (
    !readerStore.chromeVisible
    || isPointerOverChrome
    || isPopupOpen.value
    || readerStore.chapterDrawerOpen
  ) {
    return
  }
  chromeAutoHideTimer = setTimeout(() => {
    if (
      !isPointerOverChrome
      && !isPopupOpen.value
      && !readerStore.chapterDrawerOpen
    ) {
      readerStore.chromeVisible = false
    }
  }, CHROME_AUTO_HIDE_MS)
}

function handleChromeMouseEnter(): void {
  isPointerOverChrome = true
  clearChromeAutoHideTimer()
}

function handleChromeMouseLeave(): void {
  isPointerOverChrome = false
  scheduleChromeAutoHide()
}

watch(
  () => [
    readerStore.chromeVisible,
    readerStore.settingsPopupOpen,
    readerStore.chapterDrawerOpen,
    thumbnailStripOpen.value,
  ],
  ([visible, popupOpen, drawerOpen, stripOpen]) => {
    if (!visible || popupOpen || drawerOpen) closeThumbnailStrip()
    if (visible && !popupOpen && !drawerOpen && !stripOpen) {
      scheduleChromeAutoHide()
    } else {
      clearChromeAutoHideTimer()
    }
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener('pagehide', saveProgressOnPageHide)
  document.addEventListener('visibilitychange', handleVisibilityChange)
  void initializeChapter()
})

onBeforeUnmount(() => {
  if (!initializingChapter.value) void saveVisibleProgress()
})

onUnmounted(() => {
  webtoonImageObserver?.disconnect()
  webtoonImageObserver = null
  chapterInitialization?.abort()
  window.removeEventListener('pagehide', saveProgressOnPageHide)
  document.removeEventListener('visibilitychange', handleVisibilityChange)
  isReaderActive.value = false
  clearChromeAutoHideTimer()
  clearPageRetryTimers()
  clearWebtoonRetryTimers()
  dismissResumePrompt()
  if (toastTimer) clearTimeout(toastTimer)
  if (progressSaveTimer) clearTimeout(progressSaveTimer)
  clearPrefetchHideTimer()
  chapterDownloadPolling.stop()
  prefetchPolling.stop()
  readerStore.reset()
})
</script>

<template>
  <section
    class="reader-theme-scope fixed inset-0 z-[var(--z-reader)] flex flex-col select-none text-[var(--reader-text)]"
    :style="{ backgroundColor: settings.backgroundTheme }"
  >
    <!-- Next Chapter Prefetch Slim Progress Line -->
    <div
      v-if="prefetchLineVisible"
      aria-hidden="true"
      class="fixed top-0 inset-x-0 z-30 h-[3px] bg-black/25 dark:bg-white/15 pointer-events-none transition-opacity duration-300"
    >
      <div
        class="h-full bg-sky-400 transition-all duration-300 ease-out"
        :class="{ 'animate-pulse': isPrefetchDecrypting }"
        :style="{ width: `${Math.max(2, prefetchPercent)}%` }"
      />
    </div>

    <!-- Top Toolbar (Absolute Overlay for True Fullscreen when hidden) -->
    <header
      :inert="!readerStore.chromeVisible"
      class="absolute top-0 inset-x-0 z-20 bg-[var(--reader-chrome-bg)] border-b border-[var(--reader-chrome-border)] px-3 sm:px-4 pt-[env(safe-area-inset-top)] min-h-[calc(var(--reader-topbar-height)+env(safe-area-inset-top))] flex items-center justify-between gap-2 sm:gap-3 text-[var(--text-xs)] transition-opacity duration-[var(--duration-normal)]"
      :class="readerStore.chromeVisible ? 'opacity-100' : 'opacity-0 pointer-events-none'"
      @mouseenter="handleChromeMouseEnter"
      @mouseleave="handleChromeMouseLeave"
      @pointerdown="scheduleChromeAutoHide"
    >
      <div class="flex items-center gap-2 sm:gap-2.5 min-w-0">
        <button
          type="button"
          title="나가기"
          aria-label="나가기"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center shrink-0"
          @click="handleExitReader"
        >
          <AppIcon name="arrow-left" :size="16" />
        </button>
        <div class="min-w-0">
          <div class="flex items-center gap-2 min-w-0">
            <div class="font-semibold truncate text-[var(--text-sm)]">{{ readerTitle }}</div>
            <span
              v-if="readerStore.readingListPosition"
              class="px-2 py-0.5 rounded-[var(--radius-sm)] border border-[var(--reader-chrome-border)] bg-[var(--reader-control-bg)] text-[var(--text-2xs)] text-[var(--reader-text-muted)] tabular-nums shrink-0"
            >
              {{ readerStore.readingListPosition.name }} · {{ readerStore.readingListPosition.index }}/{{ readerStore.readingListPosition.total }}
            </span>
          </div>
          <div class="hidden sm:block text-[var(--text-2xs)] text-[var(--reader-text-muted)] truncate tabular-nums">
            {{ readerStore.progressPercent }}%
          </div>
        </div>
      </div>

      <div class="flex items-center gap-1.5 shrink-0">
        <button
          type="button"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
          :title="`보기 설정 (${settingSummaryBadge})`"
          aria-label="보기 설정"
          @click="readerStore.settingsPopupOpen = true"
        >
          <AppIcon name="sliders" :size="15" />
        </button>
        <button
          type="button"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center"
          :class="currentPageBookmark ? 'text-[var(--warning-foreground)]' : ''"
          :title="currentPageBookmark ? '북마크 해제' : '현재 페이지 북마크'"
          :aria-label="currentPageBookmark ? '북마크 해제' : '현재 페이지 북마크'"
          @click="handleToggleBookmark"
        >
          <AppIcon :name="currentPageBookmark ? 'bookmark-filled' : 'bookmark'" :size="15" />
        </button>
        <button
          type="button"
          class="hidden sm:inline-flex w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] items-center justify-center"
          title="현재 페이지를 표지로 지정"
          aria-label="표지 지정"
          @click="handleSetCover"
        >
          <AppIcon name="image" :size="15" />
        </button>
        <button
          type="button"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center"
          title="권 / 챕터 목록"
          aria-label="권 / 챕터 목록"
          @click="readerStore.chapterDrawerOpen = !readerStore.chapterDrawerOpen"
        >
          <AppIcon name="book-open" :size="15" />
        </button>
      </div>
    </header>

    <!-- Reader Stage -->
    <div class="flex-1 relative overflow-hidden flex items-center justify-center">
      <div
        v-if="isStageLoading"
        class="w-full max-w-xs px-4"
      >
        <div
          v-if="isDownloadProgressActive"
          class="p-4 rounded-[var(--radius-lg)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] space-y-2.5 text-[var(--text-xs)]"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium truncate">{{ downloadStageLabel }}</span>
            <span class="font-mono-code tabular-nums text-[var(--reader-text-muted)] shrink-0">
              {{ downloadPercent }}%
            </span>
          </div>
          <div class="w-full h-2 rounded-full bg-[var(--reader-control-bg)] overflow-hidden">
            <div
              class="h-full bg-sky-400 rounded-full transition-all duration-300 ease-out"
              :class="{ 'animate-pulse': downloadStatus?.status === 'DECRYPTING' }"
              :style="{ width: `${downloadPercent}%` }"
            />
          </div>
          <div
            v-if="downloadSpeedText || downloadSizeText"
            class="flex items-center justify-between gap-2 font-mono-code tabular-nums text-[var(--text-2xs)] text-[var(--reader-text-muted)]"
          >
            <span>{{ downloadSpeedText ?? '' }}</span>
            <span>{{ downloadSizeText ?? '' }}</span>
          </div>
        </div>
        <div
          v-else
          class="text-center text-[var(--text-xs)] text-[var(--reader-text-muted)]"
        >
          페이지를 불러오는 중...
        </div>
      </div>

      <div
        v-else-if="readerStore.errorMessage"
        class="p-4 rounded-[var(--radius-md)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] text-[var(--text-xs)] text-center space-y-2"
      >
        <p>{{ readerStore.errorMessage }}</p>
        <button
          type="button"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] text-[var(--primary-foreground)]"
          @click="initializeChapter()"
        >
          다시 시도
        </button>
      </div>

      <!-- Webtoon Mode (TB Vertical Scroll) -->
      <div
        v-else-if="isWebtoonMode"
        ref="webtoonViewport"
        class="w-full h-full overflow-y-auto py-4"
        @click="handleWebtoonStageClick"
        @scroll.passive="handleWebtoonScroll"
        @wheel.passive="cancelWebtoonAlignment"
        @pointerdown.passive="cancelWebtoonAlignment"
      >
        <section
          v-for="chapter in displayedWebtoonChapters"
          :key="chapter.id"
          :data-webtoon-chapter="chapter.id"
          :aria-labelledby="`webtoon-chapter-title-${chapter.id}`"
        >
          <h2
            :id="`webtoon-chapter-title-${chapter.id}`"
            class="border-y border-[var(--reader-chrome-border)] bg-[var(--reader-chrome-bg)] px-4 py-3 text-center text-sm font-semibold"
          >
            {{ chapter.title }}
          </h2>
          <div
            data-webtoon-pages
            class="flex w-full flex-col items-center"
            :style="{ paddingInline: `${settings.webtoonSideMargin}%` }"
          >
            <div
              v-for="page in chapter.totalPages"
              :key="page"
              class="relative flex w-full flex-col items-center"
            >
              <img
                :key="`${chapter.id}-${page}-${webtoonRetryCounts.get(`${chapter.id}-${page}`) ?? 0}`"
                :data-webtoon-chapter="chapter.id"
                :data-webtoon-page="page"
                :src="getWebtoonImageSrc(chapter.id, page)"
                :alt="`${page}페이지`"
                :width="webtoonImageSizes.get(`${chapter.id}-${page}`)?.width"
                :height="webtoonImageSizes.get(`${chapter.id}-${page}`)?.height"
                decoding="async"
                class="webtoon-page block h-auto max-w-full"
                :class="{
                  'opacity-0':
                    !webtoonVisibleImageKeys.has(`${chapter.id}-${page}`) ||
                    webtoonFailedKeys.has(`${chapter.id}-${page}`),
                }"
                @load="handleWebtoonImageLoad($event, chapter.id, page)"
                @error="handleWebtoonImageError(chapter.id, page)"
              />
              <div
                v-if="webtoonFailedKeys.has(`${chapter.id}-${page}`)"
                class="absolute inset-0 flex items-center justify-center p-4"
                @click.stop
              >
                <div
                  class="flex flex-col items-center gap-2.5 px-5 py-4 rounded-[var(--radius-md)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] text-[var(--text-xs)] text-center"
                >
                  <span class="text-[var(--reader-text)] font-medium">{{ page }}페이지 이미지 로드 실패</span>
                  <button
                    type="button"
                    class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium transition-colors"
                    @click.stop="retryWebtoonImage(chapter.id, page)"
                  >
                    다시 불러오기
                  </button>
                </div>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- Paged Mode (RTL / LTR, 1P / 2P) -->
      <div
        v-else
        class="w-full h-full flex items-center justify-center p-2 sm:p-3 relative touch-none"
        @touchstart="handleStageTouchStart"
        @touchmove="handleStageTouchMove"
        @touchend="handleStageTouchEnd"
        @dblclick="handleStageDoubleClick"
      >
        <!-- Left Click Zone (25%) -->
        <button
          type="button"
          tabindex="-1"
          aria-label="왼쪽 이동"
          class="absolute left-0 top-0 bottom-0 w-1/4 z-10 cursor-pointer outline-none focus:outline-none focus-visible:outline-none"
          style="outline: none"
          @click="handlePagedStageClick('left')"
        />
        <!-- Center Click Zone (50%) -->
        <button
          type="button"
          tabindex="-1"
          aria-label="툴바 토글"
          class="absolute left-1/4 right-1/4 top-0 bottom-0 z-10 cursor-pointer outline-none focus:outline-none focus-visible:outline-none"
          style="outline: none"
          @click="handlePagedStageClick('center')"
        />
        <!-- Right Click Zone (25%) -->
        <button
          type="button"
          tabindex="-1"
          aria-label="오른쪽 이동"
          class="absolute right-0 top-0 bottom-0 w-1/4 z-10 cursor-pointer outline-none focus:outline-none focus-visible:outline-none"
          style="outline: none"
          @click="handlePagedStageClick('right')"
        />

        <div
          v-if="zoomScale > 1.05"
          class="absolute top-16 right-3 z-20 flex items-center gap-1.5 px-2.5 py-1.5 rounded-[var(--radius-md)] bg-[var(--reader-popup-bg)]/95 border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] text-[var(--text-xs)]"
          @click.stop
        >
          <span class="font-mono-code tabular-nums text-[var(--reader-text)]">
            {{ zoomScale.toFixed(1) }}×
          </span>
          <button
            type="button"
            class="px-2 py-0.5 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] text-[var(--reader-text)] font-medium transition-colors"
            @click.stop="resetZoom"
          >
            1× 초기화
          </button>
        </div>

        <div
          v-if="isCurrentSpreadLoading"
          class="absolute inset-0 z-0 flex items-center justify-center pointer-events-none"
        >
          <div class="px-3 py-1.5 rounded-[var(--radius-md)] bg-black/60 text-[var(--text-xs)] text-[var(--reader-text-muted)]">
            이미지 불러오는 중...
          </div>
        </div>

        <div
          v-if="failedVisiblePages.length > 0"
          class="absolute inset-0 z-20 flex items-center justify-center gap-3 pointer-events-none px-4"
        >
          <div
            v-for="pageNum in failedVisiblePages"
            :key="`failed-${chapterId}-${pageNum}`"
            class="pointer-events-auto flex flex-col items-center justify-center gap-2.5 px-5 py-4 rounded-[var(--radius-md)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] text-[var(--text-xs)] text-center"
            @click.stop
          >
            <span class="text-[var(--reader-text)] font-medium">
              {{ orderedVisiblePages.length > 1 ? `${pageNum}페이지 이미지 로드 실패` : '이미지 로드 실패' }}
            </span>
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium transition-colors"
              @click.stop="retryPageImage(pageNum)"
            >
              다시 불러오기
            </button>
          </div>
        </div>

        <div
          :key="`${chapterId}-${orderedVisiblePages.join('-')}`"
          class="relative z-0 flex items-center justify-center max-h-full max-w-full transition-transform duration-75"
          :class="pageAnimClass"
          :style="{ transform: `translate3d(${panX}px, ${panY}px, 0) scale(${zoomScale})` }"
        >
          <img
            v-for="pageNum in orderedVisiblePages"
            v-show="!failedPages.has(pageNum)"
            :key="`${chapterId}-${pageNum}-${pageRetryCounts[pageNum] ?? 0}`"
            :src="getPagedImageSrc(pageNum)"
            :alt="`${pageNum}페이지`"
            decoding="async"
            class="max-h-dvh object-contain select-none transition-opacity duration-150"
            :class="[
              orderedVisiblePages.length === 2 ? 'max-w-[50vw]' : 'max-w-[98vw]',
              loadedPages.has(pageNum) ? 'opacity-100' : 'opacity-0',
            ]"
            @load="markPageLoaded(pageNum)"
            @error="handlePageImageError(pageNum)"
          />
        </div>
      </div>

      <!-- Webtoon Uncached Chapter Download Overlay (keeps scroll viewport mounted) -->
      <div
        v-if="!isStageLoading && webtoonDownloadOverlayVisible && isDownloadProgressActive"
        class="fixed inset-0 z-20 flex items-center justify-center pointer-events-none px-4"
      >
        <div
          class="w-full max-w-xs p-4 rounded-[var(--radius-lg)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] space-y-2.5 text-[var(--text-xs)]"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium truncate">{{ downloadStageLabel }}</span>
            <span class="font-mono-code tabular-nums text-[var(--reader-text-muted)] shrink-0">
              {{ downloadPercent }}%
            </span>
          </div>
          <div class="w-full h-2 rounded-full bg-[var(--reader-control-bg)] overflow-hidden">
            <div
              class="h-full bg-sky-400 rounded-full transition-all duration-300 ease-out"
              :class="{ 'animate-pulse': downloadStatus?.status === 'DECRYPTING' }"
              :style="{ width: `${downloadPercent}%` }"
            />
          </div>
          <div
            v-if="downloadSpeedText || downloadSizeText"
            class="flex items-center justify-between gap-2 font-mono-code tabular-nums text-[var(--text-2xs)] text-[var(--reader-text-muted)]"
          >
            <span>{{ downloadSpeedText ?? '' }}</span>
            <span>{{ downloadSizeText ?? '' }}</span>
          </div>
        </div>
      </div>

      <!-- Chapter Drawer -->
      <ChapterDrawer
        :open="readerStore.chapterDrawerOpen"
        :chapters="drawerChapters"
        :current-chapter-id="chapterId"
        :chapter-first-page-map="chapterFirstPageMap"
        @close="readerStore.chapterDrawerOpen = false"
        @select="moveToChapter"
      />

      <!-- Next Chapter Existing Progress Timer Popup (10s) -->
      <div
        v-if="resumePrompt"
        role="dialog"
        aria-label="읽기 기록 확인"
        class="fixed bottom-28 left-1/2 -translate-x-1/2 z-[var(--z-toast)] w-[min(92vw,340px)] overflow-hidden rounded-[var(--radius-lg)] bg-[var(--reader-popup-bg)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-md)] text-[var(--text-xs)]"
      >
        <div class="p-3.5 space-y-2.5">
          <div class="flex items-start justify-between gap-2">
            <div>
              <div class="font-semibold text-[var(--reader-text)]">
                이전 읽기 기록이 있습니다
              </div>
              <div class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5 tabular-nums">
                저장된 위치: {{ resumePrompt.savedPage }} / {{ resumePrompt.totalPages }}p
              </div>
            </div>
            <button
              type="button"
              title="닫기"
              aria-label="닫기"
              class="text-[var(--reader-text-muted)] hover:text-[var(--reader-text)] p-1 rounded-[var(--radius-sm)]"
              @click="continueFromSaved"
            >
              <AppIcon name="close" :size="14" />
            </button>
          </div>

          <div class="flex items-center gap-2">
            <button
              type="button"
              class="flex-1 py-1.5 px-2.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium transition-colors"
              @click="startFromBeginning"
            >
              처음부터 읽기 (1p)
            </button>
            <button
              type="button"
              class="flex-1 py-1.5 px-2.5 rounded-[var(--radius-sm)] border border-[var(--reader-chrome-border)] bg-[var(--reader-control-bg)] hover:bg-white/10 text-[var(--reader-text)] font-medium transition-colors tabular-nums"
              @click="continueFromSaved"
            >
              이어서 읽기 ({{ resumePrompt.savedPage }}p)
            </button>
          </div>
        </div>

        <!-- 10s Countdown Slim Progress Bar -->
        <div class="h-1 w-full bg-[var(--reader-control-bg)]">
          <div
            class="h-full bg-[var(--primary)] transition-[width] duration-100 ease-linear"
            :style="{ width: `${resumePromptPercent}%` }"
          />
        </div>
      </div>

      <div
        v-if="readerStore.progressConflict"
        role="status"
        class="absolute top-[var(--reader-topbar-height)] inset-x-0 z-10 flex flex-wrap items-center justify-center gap-2 border-b border-[var(--reader-popup-border)] bg-[var(--reader-popup-bg)] px-3 py-2 text-[var(--text-xs)]"
      >
        <span>다른 기기나 탭에서 읽기 위치가 바뀌었습니다.</span>
        <button
          type="button"
          class="rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] px-2.5 py-1 font-semibold"
          @click="reloadLatestProgress"
        >
          최신 위치 불러오기
        </button>
      </div>

      <!-- Reader Toast -->
      <div
        v-if="toastMessage"
        role="status"
        class="fixed bottom-16 left-1/2 -translate-x-1/2 z-[var(--z-toast)] px-3.5 py-2 rounded-[var(--radius-md)] bg-[var(--reader-toast-bg)] border border-[var(--reader-popup-border)] text-[var(--text-xs)] shadow-[var(--shadow-md)]"
      >
        {{ toastMessage }}
      </div>
    </div>

    <!-- The thumbnail tray expands above the bottom toolbar. -->
    <footer
      :inert="!readerStore.chromeVisible"
      class="absolute bottom-0 inset-x-0 z-20 border-t border-[var(--reader-chrome-border)] bg-[var(--reader-chrome-bg)] pb-[env(safe-area-inset-bottom)] text-[var(--text-xs)] transition-opacity duration-[var(--duration-normal)]"
      :class="readerStore.chromeVisible ? 'opacity-100' : 'opacity-0 pointer-events-none'"
      @mouseenter="handleChromeMouseEnter"
      @mouseleave="handleChromeMouseLeave"
      @pointerdown="scheduleChromeAutoHide"
      @input="scheduleChromeAutoHide"
    >
      <button
        v-if="readerStore.chromeVisible && readerStore.totalPages > 0"
        ref="thumbnailToggle"
        type="button"
        :aria-label="thumbnailStripOpen ? '페이지 썸네일 닫기' : '페이지 썸네일 펼치기'"
        :aria-expanded="thumbnailStripOpen"
        :aria-controls="thumbnailStripOpen ? 'reader-thumbnail-strip' : undefined"
        :title="thumbnailStripOpen ? '페이지 썸네일 닫기' : '페이지 썸네일 펼치기'"
        class="thumbnail-toggle absolute -top-px left-1/2 z-10 flex h-9 w-11 -translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full"
        @focus="clearChromeAutoHideTimer"
        @blur="scheduleChromeAutoHide"
        @keydown.space.stop
        @click="toggleThumbnailStrip"
      >
        <span class="thumbnail-toggle-disc grid size-7 place-items-center rounded-full">
          <AppIcon :name="thumbnailStripOpen ? 'chevron-down' : 'chevron-up'" :size="16" />
        </span>
      </button>

      <Transition name="thumbnail-tray" @before-leave="(tray) => tray.setAttribute('inert', '')">
        <div v-if="thumbnailStripOpen && chapterId !== null" :key="chapterId" class="thumbnail-tray">
          <div class="min-h-0 overflow-hidden">
            <ReaderThumbnailStrip
              :chapter-id="chapterId"
              :current-page="thumbnailPage"
              :total-pages="readerStore.totalPages"
              @select="selectThumbnail"
            />
          </div>
        </div>
      </Transition>

      <div class="flex min-h-[var(--reader-bottombar-height)] items-center gap-2 px-3 py-1 sm:py-0 sm:gap-3 sm:px-4">
        <button
          type="button"
          :disabled="!readerStore.prevChapter"
          title="이전 권"
          aria-label="이전 권"
          class="hidden sm:inline-flex w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] items-center justify-center disabled:opacity-40 shrink-0"
          @click="readerStore.prevChapter && moveToChapter(readerStore.prevChapter)"
        >
          <AppIcon name="chevrons-left" :size="15" />
        </button>
        <button
          type="button"
          title="이전 페이지"
          aria-label="이전 페이지"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center shrink-0"
          @click="stepPage(-1)"
        >
          <AppIcon name="chevron-left" :size="15" />
        </button>

        <div class="flex flex-1 min-w-0 items-center">
          <input
            type="range"
            min="1"
            :max="Math.max(1, readerStore.totalPages)"
            :value="sliderPage"
            :disabled="readerStore.totalPages < 1"
            aria-label="페이지 이동 슬라이더"
            class="w-full accent-[var(--primary)] cursor-pointer"
            @blur="sliderDraft = null"
            @pointercancel="sliderDraft = null"
            @input="handleSliderInput"
            @change="commitSliderPage"
          />
        </div>

        <span class="font-mono-code tabular-nums min-w-[64px] sm:min-w-[74px] text-center shrink-0">
          {{ pageIndicatorText }}
        </span>

        <button
          type="button"
          title="다음 페이지"
          aria-label="다음 페이지"
          class="min-w-11 min-h-11 sm:min-w-8 sm:min-h-8 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] inline-flex items-center justify-center shrink-0"
          @click="stepPage(1)"
        >
          <AppIcon name="chevron-right" :size="15" />
        </button>
        <button
          type="button"
          :disabled="!readerStore.nextChapter"
          title="다음 권"
          aria-label="다음 권"
          class="hidden sm:inline-flex w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] items-center justify-center disabled:opacity-40 shrink-0"
          @click="readerStore.nextChapter && moveToChapter(readerStore.nextChapter)"
        >
          <AppIcon name="chevrons-right" :size="15" />
        </button>
      </div>
    </footer>

    <!-- Dedicated Reader Settings Popup -->
    <ReaderSettingsPopup
      :open="readerStore.settingsPopupOpen"
      :settings="settings"
      :sources="sources"
      :saving="savingSettings"
      @close="readerStore.settingsPopupOpen = false"
      @update-field="handleUpdateSetting"
      @reset-field="resetField"
      @set-cover="handleSetCover"
    />
  </section>
</template>

<style scoped>
.webtoon-page:not([width]) {
  width: 100%;
  aspect-ratio: auto 1 / 2;
  object-fit: scale-down;
}

.thumbnail-toggle-disc {
  color: var(--reader-text);
  border: 1px solid var(--reader-popup-border);
  background-color: var(--reader-popup-bg);
  box-shadow: var(--shadow-sm);
  transition: background-color var(--duration-fast) ease, border-color var(--duration-fast) ease;
}

.thumbnail-toggle:hover .thumbnail-toggle-disc {
  background-color: var(--reader-toast-bg);
  border-color: var(--reader-control-border);
}

.thumbnail-toggle:focus-visible {
  outline: none;
}

.thumbnail-toggle:focus-visible .thumbnail-toggle-disc {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.thumbnail-tray {
  display: grid;
  grid-template-rows: 1fr;
}

.thumbnail-tray-enter-active,
.thumbnail-tray-leave-active {
  transition: grid-template-rows var(--duration-normal) ease;
}

.thumbnail-tray-enter-from,
.thumbnail-tray-leave-to {
  grid-template-rows: 0fr;
}

@media (prefers-reduced-motion: reduce) {
  .thumbnail-tray-enter-active,
  .thumbnail-tray-leave-active {
    transition: none;
  }
}
</style>
