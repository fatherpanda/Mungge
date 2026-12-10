import { ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import { computeVisiblePages, useReaderNavigation } from '@/composables/useReaderNavigation'
import type { ResolvedReaderSettings } from '@/types/models'

describe('computeVisiblePages', () => {
  it('returns single clamped page in 1P mode', () => {
    expect(computeVisiblePages(1, 10, 1, true)).toEqual([1])
    expect(computeVisiblePages(5, 10, 1, false)).toEqual([5])
    expect(computeVisiblePages(0, 10, 1, true)).toEqual([1])
    expect(computeVisiblePages(99, 10, 1, true)).toEqual([10])
  })

  it('computes 2P spreads with firstPageSingle = true', () => {
    expect(computeVisiblePages(1, 6, 2, true)).toEqual([1])
    expect(computeVisiblePages(2, 6, 2, true)).toEqual([2, 3])
    expect(computeVisiblePages(3, 6, 2, true)).toEqual([2, 3])
    expect(computeVisiblePages(4, 6, 2, true)).toEqual([4, 5])
    expect(computeVisiblePages(6, 6, 2, true)).toEqual([6])
  })

  it('computes 2P spreads with firstPageSingle = false', () => {
    expect(computeVisiblePages(1, 5, 2, false)).toEqual([1, 2])
    expect(computeVisiblePages(2, 5, 2, false)).toEqual([1, 2])
    expect(computeVisiblePages(3, 5, 2, false)).toEqual([3, 4])
    expect(computeVisiblePages(4, 5, 2, false)).toEqual([3, 4])
    expect(computeVisiblePages(5, 5, 2, false)).toEqual([5])
  })

  it('handles totalPages = 1 safely', () => {
    expect(computeVisiblePages(1, 1, 2, false)).toEqual([1])
    expect(computeVisiblePages(1, 1, 2, true)).toEqual([1])
  })
})

describe('useReaderNavigation', () => {
  function setup(
    initialPage: number,
    total: number,
    partialSettings: Partial<Pick<ResolvedReaderSettings, 'readDirection' | 'pageSize' | 'firstPageSingle'>> = {},
  ) {
    const currentPage = ref(initialPage)
    const totalPages = ref(total)
    const settings = ref<Pick<ResolvedReaderSettings, 'readDirection' | 'pageSize' | 'firstPageSingle'>>({
      readDirection: 'RTL',
      pageSize: 2,
      firstPageSingle: true,
      ...partialSettings,
    })
    const onPageChange = vi.fn((page: number) => {
      currentPage.value = page
    })
    const onBoundary = vi.fn()

    const nav = useReaderNavigation({
      currentPage,
      totalPages,
      settings,
      onPageChange,
      onBoundary,
    })

    return { currentPage, totalPages, settings, onPageChange, onBoundary, nav }
  }

  it('orders visible pages right-to-left in RTL and left-to-right in LTR', () => {
    const rtl = setup(2, 10, { readDirection: 'RTL', pageSize: 2, firstPageSingle: true })
    expect(rtl.nav.visiblePages.value).toEqual([2, 3])
    expect(rtl.nav.orderedVisiblePages.value).toEqual([3, 2])

    const ltr = setup(2, 10, { readDirection: 'LTR', pageSize: 2, firstPageSingle: true })
    expect(ltr.nav.visiblePages.value).toEqual([2, 3])
    expect(ltr.nav.orderedVisiblePages.value).toEqual([2, 3])
  })

  it('maps left/right side clicks according to RTL and LTR direction', () => {
    const rtl = setup(2, 10, { readDirection: 'RTL', pageSize: 2, firstPageSingle: true })
    rtl.nav.stepBySide('left')
    expect(rtl.currentPage.value).toBe(4)
    rtl.nav.stepBySide('right')
    expect(rtl.currentPage.value).toBe(2)

    const ltr = setup(2, 10, { readDirection: 'LTR', pageSize: 2, firstPageSingle: true })
    ltr.nav.stepBySide('right')
    expect(ltr.currentPage.value).toBe(4)
    ltr.nav.stepBySide('left')
    expect(ltr.currentPage.value).toBe(2)
  })

  it('invokes boundary callbacks at first and last spread', () => {
    const { nav, onBoundary } = setup(1, 3, { readDirection: 'RTL', pageSize: 2, firstPageSingle: true })
    expect(nav.stepPage(-1)).toBe('prev-chapter')
    expect(onBoundary).toHaveBeenCalledWith('prev-chapter')

    nav.stepPage(1) // -> [2, 3]
    expect(nav.stepPage(1)).toBe('next-chapter')
    expect(onBoundary).toHaveBeenCalledWith('next-chapter')
  })

  it('steps single pages in TB webtoon mode regardless of pageSize', () => {
    const { currentPage, nav } = setup(2, 5, { readDirection: 'TB', pageSize: 2, firstPageSingle: false })
    expect(nav.visiblePages.value).toEqual([2])
    nav.stepBySide('right')
    expect(currentPage.value).toBe(3)
    nav.stepBySide('left')
    expect(currentPage.value).toBe(2)
  })
})
