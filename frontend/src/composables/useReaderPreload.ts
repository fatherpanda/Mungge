import { ref, watch, type Ref } from 'vue'

export interface UseReaderPreloadOptions {
  chapterId: Ref<number | null>
  currentPage: Ref<number>
  totalPages: Ref<number>
  getPageUrl: (chapterId: number, pageNumber: number) => string
  shouldPreloadPageImages?: () => boolean
  onPagePreloaded?: (chapterId: number, pageNumber: number) => void
  onPrefetchNextChapter?: (chapterId: number) => Promise<void> | void
  /** 현재 페이지 기준 앞뒤 프리로드 반경 (기본 3페이지) */
  radius?: number
  /** 다음 권 Prefetch 트리거 진행률 임계치 (기본 0.75 = 75%) */
  prefetchThreshold?: number
}

/**
 * 뷰어 이미지 프리로드(앞뒤 3페이지) + 75% 진행률 도달 시 다음 권 1회 Prefetch Composable.
 */
export function useReaderPreload(options: UseReaderPreloadOptions) {
  const radius = options.radius ?? 3
  const prefetchThreshold = options.prefetchThreshold ?? 0.75

  const preloadedUrls = new Set<string>()
  const prefetchedChapterIds = new Set<number>()
  const prefetchedNext = ref(false)
  const prefetching = ref(false)

  function preloadImage(chapterId: number, pageNumber: number, url: string): void {
    if (typeof window === 'undefined' || !url || preloadedUrls.has(url)) {
      return
    }
    preloadedUrls.add(url)
    const img = new Image()
    img.decoding = 'async'
    let notified = false
    const notifyLoaded = () => {
      if (notified) return
      notified = true
      options.onPagePreloaded?.(chapterId, pageNumber)
    }
    img.onload = notifyLoaded
    img.src = url
    if (img.complete && img.naturalWidth > 0) {
      notifyLoaded()
    }
  }

  function preloadAround(chapterId: number, page: number, total: number): void {
    if (total <= 0) return
    const start = Math.max(1, page - radius)
    const end = Math.min(total, page + radius)
    for (let p = start; p <= end; p += 1) {
      preloadImage(chapterId, p, options.getPageUrl(chapterId, p))
    }
  }

  async function maybePrefetchNextChapter(chapterId: number, page: number, total: number): Promise<void> {
    if (total <= 0 || !options.onPrefetchNextChapter) return
    if (prefetchedChapterIds.has(chapterId)) return

    const ratio = page / total
    if (ratio < prefetchThreshold) return

    prefetchedChapterIds.add(chapterId)
    prefetching.value = true
    try {
      await options.onPrefetchNextChapter(chapterId)
      prefetchedNext.value = true
    } catch {
      // 실패 시 다음 페이지 이동에서 재시도 가능하도록 해제
      prefetchedChapterIds.delete(chapterId)
    } finally {
      prefetching.value = false
    }
  }

  function resetPreloadState(): void {
    preloadedUrls.clear()
    prefetchedNext.value = false
    prefetching.value = false
  }

  watch(
    () => options.chapterId.value,
    (nextId, prevId) => {
      if (nextId !== prevId) {
        resetPreloadState()
        if (nextId !== null) {
          prefetchedNext.value = prefetchedChapterIds.has(nextId)
        }
      }
    },
  )

  watch(
    [
      options.chapterId,
      options.currentPage,
      options.totalPages,
      () => options.shouldPreloadPageImages?.() ?? true,
    ],
    ([chapterId, page, total, canPreload]) => {
      if (chapterId === null || total <= 0) return
      if (canPreload) preloadAround(chapterId, page, total)
      void maybePrefetchNextChapter(chapterId, page, total)
    },
    { immediate: true },
  )

  return {
    prefetchedNext,
    prefetching,
    preloadAround,
    resetPreloadState,
  }
}
