import { nextTick, onBeforeUnmount, ref, watch, type Ref } from 'vue'

interface WebtoonPosition {
  chapterId: number
  page: number
}

export function useWebtoonPosition(
  currentChapterId: Readonly<Ref<number | null>>,
  currentPage: Readonly<Ref<number>>,
  chapterIds: Readonly<Ref<number[]>>,
  onPositionChange: (position: WebtoonPosition) => void,
) {
  const viewport = ref<HTMLElement | null>(null)
  let alignment: AbortController | null = null
  let scrollFrame: number | null = null

  function findChapter(chapterId: number): HTMLElement | null {
    return viewport.value?.querySelector<HTMLElement>(`[data-webtoon-chapter="${chapterId}"]`) ?? null
  }

  function visiblePosition(): WebtoonPosition | null {
    const container = viewport.value
    if (!container || alignment) return null

    const midpoint = container.getBoundingClientRect().top + container.clientHeight / 2
    const chapters = Array.from(container.children) as HTMLElement[]
    const chapter = chapters.find(section => section.getBoundingClientRect().bottom > midpoint) ?? chapters.at(-1)
    const pages = chapter?.querySelector('[data-webtoon-pages]')?.children
    if (!chapter || !pages?.length) return null

    let first = 0
    let last = pages.length - 1
    if (chapter === chapters.at(-1) && container.scrollHeight - container.scrollTop - container.clientHeight <= 1) {
      first = last
    }
    while (first < last) {
      const middle = Math.floor((first + last) / 2)
      if (pages[middle].getBoundingClientRect().bottom <= midpoint) first = middle + 1
      else last = middle
    }
    return { chapterId: Number(chapter.dataset.webtoonChapter), page: first + 1 }
  }

  function cancelAlignment(): void {
    alignment?.abort()
    alignment = null
  }

  function cancelScrollFrame(): void {
    if (scrollFrame === null) return
    cancelAnimationFrame(scrollFrame)
    scrollFrame = null
  }

  function flushScroll(): void {
    if (scrollFrame === null) return
    cancelScrollFrame()
    const position = visiblePosition()
    if (position && (position.chapterId !== currentChapterId.value || position.page !== currentPage.value)) {
      onPositionChange(position)
    }
  }

  function handleScroll(): void {
    if (alignment || scrollFrame !== null) return
    scrollFrame = requestAnimationFrame(flushScroll)
  }

  function scrollToPage(page: number, block: ScrollLogicalPosition = 'start'): void {
    if (currentChapterId.value === null) return
    const item = findChapter(currentChapterId.value)?.querySelector<HTMLElement>('[data-webtoon-pages]')
      ?.children.item(page - 1)
    const image = item instanceof HTMLImageElement ? item : item?.querySelector('img') ?? null
    if (!(item instanceof HTMLElement) || !(image instanceof HTMLImageElement) || !viewport.value) return

    cancelScrollFrame()
    cancelAlignment()
    const request = new AbortController()
    alignment = request

    const align = () => item.scrollIntoView({ block, inline: 'nearest' })
    const settle = () => requestAnimationFrame(() => {
      if (request.signal.aborted) return
      align()
      requestAnimationFrame(() => {
        if (alignment === request) cancelAlignment()
      })
    })

    align()
    const hasSrc = Boolean(image.currentSrc || image.getAttribute('src'))
    if (hasSrc && image.complete) {
      settle()
    } else {
      const listenerOptions = { once: true, signal: request.signal }
      image.addEventListener('load', settle, listenerOptions)
      image.addEventListener('error', settle, listenerOptions)
      image.loading = 'eager'
    }
  }

  // Keep the on-screen section in place when the sections above it change.
  watch(() => chapterIds.value.join(','), async () => {
    const container = viewport.value
    const anchor = currentChapterId.value === null ? null : findChapter(currentChapterId.value)
    if (!container || !anchor) return
    const top = anchor.getBoundingClientRect().top
    await nextTick()
    if (viewport.value !== container || !container.contains(anchor)) return
    container.scrollTop += anchor.getBoundingClientRect().top - top
  })

  watch(viewport, (container) => {
    cancelScrollFrame()
    cancelAlignment()
    if (container) scrollToPage(currentPage.value, currentPage.value === 1 ? 'start' : 'center')
  }, { flush: 'post' })

  onBeforeUnmount(() => {
    flushScroll()
    cancelAlignment()
  })

  return { viewport, handleScroll, flushScroll, scrollToPage, cancelAlignment }
}
