import { computed, type Ref } from 'vue'
import type { PageSize, ResolvedReaderSettings } from '@/types/models'

export type NavigationBoundary = 'prev-chapter' | 'next-chapter' | null

export interface UseReaderNavigationOptions {
  currentPage: Ref<number>
  totalPages: Ref<number>
  settings: Ref<Pick<ResolvedReaderSettings, 'readDirection' | 'pageSize' | 'firstPageSingle'>>
  onPageChange: (page: number) => void
  onBoundary?: (boundary: Exclude<NavigationBoundary, null>) => void
}

/**
 * 1P / 2P 스프레드(firstPageSingle 책별 보정 포함) 페이지 목록을 오름차순으로 계산합니다.
 * - firstPageSingle = true : [1], [2, 3], [4, 5], ...
 * - firstPageSingle = false: [1, 2], [3, 4], [5, 6], ...
 */
export function computeVisiblePages(
  page: number,
  total: number,
  pageSize: PageSize,
  firstPageSingle: boolean,
): number[] {
  const safeTotal = Math.max(1, total)
  const clamped = Math.min(Math.max(1, Math.floor(page)), safeTotal)

  if (pageSize === 1 || safeTotal === 1) {
    return [clamped]
  }

  if (firstPageSingle) {
    if (clamped === 1) {
      return [1]
    }
    const start = clamped % 2 === 0 ? clamped : clamped - 1
    return start + 1 <= safeTotal ? [start, start + 1] : [start]
  }

  const start = clamped % 2 === 1 ? clamped : clamped - 1
  return start + 1 <= safeTotal ? [start, start + 1] : [start]
}

/**
 * 만화 뷰어 페이지 탐색 Composable (1P/2P, firstPageSingle, RTL/LTR/TB 배치).
 */
export function useReaderNavigation(options: UseReaderNavigationOptions) {
  const isWebtoonMode = computed(() => options.settings.value.readDirection === 'TB')
  const isRtl = computed(() => options.settings.value.readDirection === 'RTL')

  const visiblePages = computed<number[]>(() => {
    if (isWebtoonMode.value) {
      return [Math.min(Math.max(1, options.currentPage.value), Math.max(1, options.totalPages.value))]
    }
    return computeVisiblePages(
      options.currentPage.value,
      options.totalPages.value,
      options.settings.value.pageSize,
      options.settings.value.firstPageSingle,
    )
  })

  /**
   * 화면 좌→우 렌더링 순서.
   * RTL(우→좌 읽기)에서는 낮은 페이지 번호가 오른쪽에 오도록 배열을 뒤집습니다.
   */
  const orderedVisiblePages = computed<number[]>(() => {
    const pages = visiblePages.value
    return isRtl.value ? [...pages].reverse() : pages
  })

  const pageIndicatorText = computed(() => {
    const total = Math.max(1, options.totalPages.value)
    if (isWebtoonMode.value) {
      return `${options.currentPage.value} / ${total}`
    }
    const pages = visiblePages.value
    if (pages.length === 2) {
      return `${pages[0]}-${pages[1]} / ${total}`
    }
    return `${pages[0]} / ${total}`
  })

  const canGoPrev = computed(() => visiblePages.value[0] > 1)
  const canGoNext = computed(() => visiblePages.value[visiblePages.value.length - 1] < options.totalPages.value)

  function jumpToPage(targetPage: number): void {
    const safeTotal = Math.max(1, options.totalPages.value)
    const clamped = Math.min(Math.max(1, Math.floor(targetPage)), safeTotal)
    options.onPageChange(clamped)
  }

  function stepPage(delta: -1 | 1): NavigationBoundary {
    const total = Math.max(1, options.totalPages.value)

    if (isWebtoonMode.value || options.settings.value.pageSize === 1) {
      const next = options.currentPage.value + delta
      if (next < 1) {
        options.onBoundary?.('prev-chapter')
        return 'prev-chapter'
      }
      if (next > total) {
        options.onBoundary?.('next-chapter')
        return 'next-chapter'
      }
      options.onPageChange(next)
      return null
    }

    const currentSpread = visiblePages.value
    if (delta > 0) {
      const nextAnchor = currentSpread[currentSpread.length - 1] + 1
      if (nextAnchor > total) {
        options.onBoundary?.('next-chapter')
        return 'next-chapter'
      }
      options.onPageChange(nextAnchor)
      return null
    }

    const prevAnchor = currentSpread[0] - 1
    if (prevAnchor < 1) {
      options.onBoundary?.('prev-chapter')
      return 'prev-chapter'
    }
    const prevSpread = computeVisiblePages(
      prevAnchor,
      total,
      options.settings.value.pageSize,
      options.settings.value.firstPageSingle,
    )
    options.onPageChange(prevSpread[0])
    return null
  }

  function stepBySide(side: 'left' | 'right'): NavigationBoundary {
    if (isWebtoonMode.value) {
      return stepPage(side === 'left' ? -1 : 1)
    }
    if (isRtl.value) {
      return stepPage(side === 'left' ? 1 : -1)
    }
    return stepPage(side === 'left' ? -1 : 1)
  }

  return {
    isWebtoonMode,
    isRtl,
    visiblePages,
    orderedVisiblePages,
    pageIndicatorText,
    canGoPrev,
    canGoNext,
    jumpToPage,
    stepPage,
    stepBySide,
  }
}
