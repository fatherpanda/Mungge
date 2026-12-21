import { ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import {
  canPanViewport,
  canWheelPanViewport,
  computeHeightEdgeOverscrollSide,
  computeHeightEdgePullOffset,
  computeWheelZoomScale,
  PAGED_EDGE_PULL_MAX,
  PAGED_EDGE_TURN_THRESHOLD,
  PAGED_PAN_DRAG_THRESHOLD,
  PAGED_ZOOM_MAX,
  PAGED_ZOOM_MIN,
  resetScrollPosition,
  resolveDragScrollAlign,
  resolveDragSlideDirection,
  resolveNavigationSlideDirection,
  resolvePagedTransitionName,
  usePagedStagePan,
} from '@/composables/usePagedStagePan'
import { useReaderNavigation } from '@/composables/useReaderNavigation'
import type { PageFitMode, ReadDirection } from '@/types/models'

function createMockViewport(dims: {
  clientWidth: number
  scrollWidth: number
  clientHeight: number
  scrollHeight: number
  scrollLeft?: number
  scrollTop?: number
}): HTMLElement {
  const el = {
    clientWidth: dims.clientWidth,
    scrollWidth: dims.scrollWidth,
    clientHeight: dims.clientHeight,
    scrollHeight: dims.scrollHeight,
    scrollLeft: dims.scrollLeft ?? 0,
    scrollTop: dims.scrollTop ?? 0,
    setPointerCapture: vi.fn(),
    hasPointerCapture: vi.fn(() => false),
    releasePointerCapture: vi.fn(),
  }
  return el as unknown as HTMLElement
}

function createPointerEvent(overrides: Partial<PointerEvent> = {}): PointerEvent {
  return {
    type: 'pointerup',
    pointerId: 1,
    pointerType: 'mouse',
    isPrimary: true,
    button: 0,
    clientX: 100,
    clientY: 100,
    target: null,
    ...overrides,
  } as unknown as PointerEvent
}

function createClickEvent(detail = 1) {
  return {
    detail,
    preventDefault: vi.fn(),
    stopPropagation: vi.fn(),
  } as unknown as MouseEvent
}

describe('canPanViewport', () => {
  it('returns false in screen mode or when null', () => {
    const el = createMockViewport({ clientWidth: 400, scrollWidth: 900, clientHeight: 600, scrollHeight: 1200 })
    expect(canPanViewport(null, 'height')).toBe(false)
    expect(canPanViewport(el, 'screen')).toBe(false)
  })

  it('checks horizontal overflow in height mode and vertical overflow in width mode', () => {
    const wide = createMockViewport({ clientWidth: 400, scrollWidth: 800, clientHeight: 600, scrollHeight: 600 })
    const tall = createMockViewport({ clientWidth: 400, scrollWidth: 400, clientHeight: 600, scrollHeight: 1200 })

    expect(canPanViewport(wide, 'height')).toBe(true)
    expect(canPanViewport(wide, 'width')).toBe(false)
    expect(canPanViewport(tall, 'width')).toBe(true)
    expect(canPanViewport(tall, 'height')).toBe(false)
  })
})

describe('canWheelPanViewport', () => {
  it('only interrupts height alignment for a wheel motion that can pan the horizontal axis', () => {
    const el = createMockViewport({
      clientWidth: 400, scrollWidth: 900, clientHeight: 600, scrollHeight: 600, scrollLeft: 500,
    })
    const wheel = { deltaX: 0, deltaY: 120, shiftKey: false, ctrlKey: false }

    expect(canWheelPanViewport(el, 'height', wheel)).toBe(false)
    expect(canWheelPanViewport(el, 'height', { ...wheel, deltaX: 120 })).toBe(false)
    expect(canWheelPanViewport(el, 'height', { ...wheel, deltaX: -120 })).toBe(true)
    expect(canWheelPanViewport(el, 'height', { ...wheel, deltaX: -120, ctrlKey: true })).toBe(false)
    expect(canWheelPanViewport(el, 'height', { ...wheel, deltaX: -120, metaKey: true })).toBe(false)

    el.scrollLeft = 0
    expect(canWheelPanViewport(el, 'height', { ...wheel, shiftKey: true })).toBe(true)
  })

  it('only interrupts width alignment when the viewport can pan vertically', () => {
    const el = createMockViewport({
      clientWidth: 400, scrollWidth: 400, clientHeight: 600, scrollHeight: 1000,
    })
    const wheel = { deltaX: 0, deltaY: 120, shiftKey: false, ctrlKey: false }

    expect(canWheelPanViewport(el, 'width', wheel)).toBe(true)
    expect(canWheelPanViewport(el, 'width', { ...wheel, deltaY: -120 })).toBe(false)
    expect(canWheelPanViewport(el, 'width', { ...wheel, shiftKey: true })).toBe(false)
    expect(canWheelPanViewport(el, 'screen', wheel)).toBe(false)
  })
})

describe('resetScrollPosition', () => {
  it('resets screen and width modes to top-left (0, 0)', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 800,
      clientHeight: 600,
      scrollHeight: 1200,
      scrollLeft: 120,
      scrollTop: 340,
    })
    resetScrollPosition(el, 'screen', 'RTL')
    expect(el.scrollLeft).toBe(0)
    expect(el.scrollTop).toBe(0)

    el.scrollLeft = 50
    el.scrollTop = 200
    resetScrollPosition(el, 'width', 'RTL')
    expect(el.scrollLeft).toBe(0)
    expect(el.scrollTop).toBe(0)
  })

  it('aligns height mode to left edge for LTR and right edge for RTL', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 250,
      scrollTop: 20,
    })

    resetScrollPosition(el, 'height', 'LTR')
    expect(el.scrollLeft).toBe(0)
    expect(el.scrollTop).toBe(0)

    resetScrollPosition(el, 'height', 'RTL')
    expect(el.scrollLeft).toBe(600)
    expect(el.scrollTop).toBe(0)
  })

  it('overrides readDirection in height mode when edgeAlign is provided', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 250,
      scrollTop: 20,
    })

    resetScrollPosition(el, 'height', 'RTL', 'left')
    expect(el.scrollLeft).toBe(0)
    expect(el.scrollTop).toBe(0)

    resetScrollPosition(el, 'height', 'LTR', 'right')
    expect(el.scrollLeft).toBe(600)
    expect(el.scrollTop).toBe(0)
  })
})

describe('usePagedStagePan', () => {
  it('allows clicks through when pointer movement stays below the drag threshold', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 900,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 100,
    })
    const onUserScroll = vi.fn()
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onUserScroll,
    })

    pan.handlePointerDown(createPointerEvent({ clientX: 200, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ clientX: 200 + PAGED_PAN_DRAG_THRESHOLD - 2, clientY: 200 }))
    expect(pan.isDragging.value).toBe(false)
    expect(el.scrollLeft).toBe(100)
    expect(onUserScroll).not.toHaveBeenCalled()

    pan.handlePointerEnd(createPointerEvent({ clientX: 204, clientY: 200 }))
    const click = createClickEvent(1)
    pan.handleClickCapture(click)
    expect(click.preventDefault).not.toHaveBeenCalled()
    expect(click.stopPropagation).not.toHaveBeenCalled()
  })

  it('pans horizontally in height mode and suppresses the subsequent mouse click', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 200,
    })
    const onUserScroll = vi.fn()
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onUserScroll,
    })

    pan.handlePointerDown(createPointerEvent({ clientX: 300, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ clientX: 220, clientY: 202 }))
    expect(pan.isDragging.value).toBe(true)
    expect(el.scrollLeft).toBe(280)
    expect(onUserScroll).toHaveBeenCalledTimes(1)

    pan.handlePointerEnd(createPointerEvent({ clientX: 220, clientY: 202 }))
    expect(pan.isDragging.value).toBe(false)

    const click = createClickEvent(1)
    pan.handleClickCapture(click)
    expect(click.preventDefault).toHaveBeenCalledTimes(1)
    expect(click.stopPropagation).toHaveBeenCalledTimes(1)

    // Next normal click is not suppressed
    const nextClick = createClickEvent(1)
    pan.handleClickCapture(nextClick)
    expect(nextClick.preventDefault).not.toHaveBeenCalled()
  })

  it('uses the same edge turn for a primary touch and suppresses its follow-up click', () => {
    const el = createMockViewport({
      clientWidth: 400, scrollWidth: 1000, clientHeight: 600, scrollHeight: 600, scrollLeft: 80,
    })
    const onEdgeTurn = vi.fn()
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onEdgeTurn,
    })
    const touch = (type: string, clientX: number, clientY = 100) =>
      createPointerEvent({ type, pointerType: 'touch', clientX, clientY })

    pan.handlePointerDown(touch('pointerdown', 200))
    pan.handlePointerMove(touch('pointermove', 210, 145))
    expect(el.scrollLeft).toBe(80)
    pan.handlePointerMove(touch('pointermove', 250))
    expect(el.scrollLeft).toBe(30)
    pan.handlePointerMove(touch('pointermove', 352))
    expect(el.scrollLeft).toBe(0)
    pan.handlePointerEnd(touch('pointerup', 352))
    pan.handlePointerEnd(touch('lostpointercapture', 352))
    expect(onEdgeTurn).toHaveBeenCalledExactlyOnceWith('left')

    const click = createClickEvent()
    pan.handleClickCapture(click)
    expect(click.preventDefault).toHaveBeenCalledOnce()
  })

  it('pans vertically in width mode and ignores touch or zoomed interactions', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 400,
      clientHeight: 600,
      scrollHeight: 1600,
      scrollTop: 100,
    })
    const zoomScale = ref(1)
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('width'),
      readDirection: ref<ReadDirection>('RTL'),
      zoomScale,
    })

    // Touch events should be left to native scrolling
    pan.handlePointerDown(createPointerEvent({ pointerType: 'touch', clientX: 100, clientY: 300 }))
    pan.handlePointerMove(createPointerEvent({ pointerType: 'touch', clientX: 100, clientY: 200 }))
    expect(pan.isDragging.value).toBe(false)
    expect(el.scrollTop).toBe(100)

    // Mouse drag pans vertically
    pan.handlePointerDown(createPointerEvent({ pointerType: 'mouse', clientX: 100, clientY: 300 }))
    pan.handlePointerMove(createPointerEvent({ pointerType: 'mouse', clientX: 102, clientY: 210 }))
    expect(pan.isDragging.value).toBe(true)
    expect(el.scrollTop).toBe(190)
    pan.handlePointerEnd(createPointerEvent({ pointerType: 'mouse', clientX: 102, clientY: 210 }))

    // Keyboard-initiated click (detail === 0) is never suppressed
    const keyClick = createClickEvent(0)
    pan.handleClickCapture(keyClick)
    expect(keyClick.preventDefault).not.toHaveBeenCalled()

    // Zoomed state ignores drag panning
    zoomScale.value = 2
    pan.handlePointerDown(createPointerEvent({ pointerType: 'mouse', clientX: 100, clientY: 300 }))
    pan.handlePointerMove(createPointerEvent({ pointerType: 'mouse', clientX: 100, clientY: 200 }))
    expect(pan.isDragging.value).toBe(false)
    expect(el.scrollTop).toBe(190)
  })
})

describe('computeWheelZoomScale', () => {
  it('zooms smoothly between 1x and 3x and snaps near 1x back to 1', () => {
    const zoomedIn = computeWheelZoomScale(1, -120)
    expect(zoomedIn).toBeGreaterThan(1.2)
    expect(zoomedIn).toBeLessThan(1.4)

    const zoomedOut = computeWheelZoomScale(zoomedIn, 120)
    expect(zoomedOut).toBe(PAGED_ZOOM_MIN)

    expect(computeWheelZoomScale(1.01, 5)).toBe(PAGED_ZOOM_MIN)
    expect(computeWheelZoomScale(2.8, -500)).toBe(PAGED_ZOOM_MAX)
    expect(computeWheelZoomScale(1.2, 500)).toBe(PAGED_ZOOM_MIN)
  })

  it('normalizes line/page delta modes and ignores zero or non-finite deltas', () => {
    expect(computeWheelZoomScale(1.5, 0)).toBe(1.5)
    expect(computeWheelZoomScale(1.5, Number.NaN)).toBe(1.5)
    expect(computeWheelZoomScale(1, -5, 1)).toBeGreaterThan(1.1)
    expect(computeWheelZoomScale(1, -1, 2)).toBeGreaterThan(1.5)
  })
})

describe('usePagedStagePan zoomed drag panning', () => {
  it('pans panX/panY with mouse drag when zoomed without scrolling or triggering edge turns', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 1000,
      scrollLeft: 200,
      scrollTop: 150,
    })
    const zoomScale = ref(2)
    const panX = ref(10)
    const panY = ref(-20)
    const onEdgeTurn = vi.fn()
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale,
      panX,
      panY,
      onEdgeTurn,
    })

    expect(pan.syncScrollable()).toBe(true)

    // Movement below threshold does not start dragging or pan
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 200, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 203, clientY: 202 }))
    expect(pan.isDragging.value).toBe(false)
    expect(panX.value).toBe(10)
    expect(panY.value).toBe(-20)

    // Drag past threshold updates panX/panY only
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 320, clientY: 140 }))
    expect(pan.isDragging.value).toBe(true)
    expect(panX.value).toBe(130)
    expect(panY.value).toBe(-80)
    expect(el.scrollLeft).toBe(200)
    expect(el.scrollTop).toBe(150)

    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 320, clientY: 140 }))
    expect(pan.isDragging.value).toBe(false)
    expect(onEdgeTurn).not.toHaveBeenCalled()

    // Follow-up click is suppressed so click zones do not turn pages
    const click = createClickEvent(1)
    pan.handleClickCapture(click)
    expect(click.preventDefault).toHaveBeenCalledTimes(1)
    expect(click.stopPropagation).toHaveBeenCalledTimes(1)
  })

  it('ignores touch and secondary mouse button drags when zoomed', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 400,
      clientHeight: 600,
      scrollHeight: 600,
    })
    const panX = ref(0)
    const panY = ref(0)
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('screen'),
      readDirection: ref<ReadDirection>('RTL'),
      zoomScale: ref(2),
      panX,
      panY,
    })

    // Touch drag while zoomed is handled by ReaderView touch handlers
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', pointerType: 'touch', clientX: 100, clientY: 100 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', pointerType: 'touch', clientX: 200, clientY: 200 }))
    expect(pan.isDragging.value).toBe(false)
    expect(panX.value).toBe(0)

    // Secondary button ignored
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', pointerType: 'mouse', button: 2, clientX: 100, clientY: 100 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', pointerType: 'mouse', button: 2, clientX: 200, clientY: 200 }))
    expect(pan.isDragging.value).toBe(false)
    expect(panX.value).toBe(0)
  })
})

describe('computeHeightEdgeOverscrollSide', () => {
  it('triggers only when overscroll past the left or right edge reaches the threshold', () => {
    // Already at left edge (0)
    expect(computeHeightEdgeOverscrollSide(0, 600, PAGED_EDGE_TURN_THRESHOLD - 1, 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(0, 600, PAGED_EDGE_TURN_THRESHOLD, 0)).toBe('left')
    // Already at right edge (600)
    expect(computeHeightEdgeOverscrollSide(600, 600, -(PAGED_EDGE_TURN_THRESHOLD - 1), 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(600, 600, -PAGED_EDGE_TURN_THRESHOLD, 0)).toBe('right')
  })

  it('requires extra drag past the edge when starting from the middle of a scrollable spread', () => {
    // Start at scrollLeft=200 of max=600: reaching 0 (dx=200) or 40px past (dx=240) should not flip
    expect(computeHeightEdgeOverscrollSide(200, 600, 200, 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(200, 600, 200 + PAGED_EDGE_TURN_THRESHOLD - 1, 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(200, 600, 200 + PAGED_EDGE_TURN_THRESHOLD, 0)).toBe('left')

    // Scrolling right to max=600 (dx=-400) + extra overscroll
    expect(computeHeightEdgeOverscrollSide(200, 600, -400, 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(200, 600, -(400 + PAGED_EDGE_TURN_THRESHOLD - 1), 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(200, 600, -(400 + PAGED_EDGE_TURN_THRESHOLD), 0)).toBe('right')
  })

  it('supports drag turns when there is no horizontal overflow and ignores vertical drags', () => {
    expect(computeHeightEdgeOverscrollSide(0, 0, PAGED_EDGE_TURN_THRESHOLD, 0)).toBe('left')
    expect(computeHeightEdgeOverscrollSide(0, 0, -PAGED_EDGE_TURN_THRESHOLD, 0)).toBe('right')
    expect(computeHeightEdgeOverscrollSide(0, 0, PAGED_EDGE_TURN_THRESHOLD - 10, 0)).toBeNull()
    expect(computeHeightEdgeOverscrollSide(0, 0, PAGED_EDGE_TURN_THRESHOLD, PAGED_EDGE_TURN_THRESHOLD)).toBeNull()
  })
})

describe('usePagedStagePan height-mode edge turn', () => {
  it('turns pages in LTR and RTL directions on edge overscroll and suppresses the click', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 600, // right edge
    })
    const currentPage = ref(3)
    const totalPages = ref(10)
    const settings = ref({
      readDirection: 'LTR' as ReadDirection,
      pageSize: 1 as const,
      firstPageSingle: true,
    })
    const nav = useReaderNavigation({
      currentPage,
      totalPages,
      settings,
      onPageChange: (page) => {
        currentPage.value = page
      },
    })
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onEdgeTurn: (side) => nav.stepBySide(side),
    })

    // LTR: right edge + drag left => next page (4)
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 300, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 202 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 202 }))
    expect(currentPage.value).toBe(4)

    // Subsequent click is suppressed so no double page turn occurs
    const click = createClickEvent(1)
    pan.handleClickCapture(click)
    expect(click.preventDefault).toHaveBeenCalledTimes(1)
    expect(click.stopPropagation).toHaveBeenCalledTimes(1)

    // LTR: left edge + drag right => prev page (3)
    el.scrollLeft = 0
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 100, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(currentPage.value).toBe(3)

    // RTL: left edge + drag right => next page (4), right edge + drag left => prev page (3)
    settings.value.readDirection = 'RTL'
    el.scrollLeft = 0
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 100, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(currentPage.value).toBe(4)

    el.scrollLeft = 600
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 300, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(currentPage.value).toBe(3)
  })

  it('handles middle-to-edge continuous drag, non-overflow drag, and ignores pointercancel', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 100,
    })
    const onEdgeTurn = vi.fn()
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onEdgeTurn,
    })

    // Middle (100) -> reach left edge (dx=100) + 30px (< 72): no turn
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 100, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 230, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 230, clientY: 200 }))
    expect(el.scrollLeft).toBe(0)
    expect(onEdgeTurn).not.toHaveBeenCalled()

    // Middle (100) -> reach left edge + 72px past: turns 'left'
    el.scrollLeft = 100
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 100, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 200 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 200 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(onEdgeTurn).toHaveBeenCalledWith('left')

    // pointercancel should not turn page
    onEdgeTurn.mockClear()
    el.scrollLeft = 0
    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 100, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointercancel', clientX: 100 + PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(onEdgeTurn).not.toHaveBeenCalled()

    // No horizontal overflow (scrollWidth === clientWidth): drag still turns page
    const noOverflowEl = createMockViewport({
      clientWidth: 400,
      scrollWidth: 400,
      clientHeight: 600,
      scrollHeight: 600,
    })
    const panNoOverflow = usePagedStagePan({
      viewport: ref(noOverflowEl),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onEdgeTurn,
    })
    panNoOverflow.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 300, clientY: 200 }))
    panNoOverflow.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    panNoOverflow.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(onEdgeTurn).toHaveBeenCalledWith('right')
  })

  it('keeps click suppression intact when onEdgeTurn synchronously calls cancelDrag', () => {
    const el = createMockViewport({
      clientWidth: 400,
      scrollWidth: 1000,
      clientHeight: 600,
      scrollHeight: 600,
      scrollLeft: 600,
    })
    const turned: string[] = []
    const pan = usePagedStagePan({
      viewport: ref(el),
      fitMode: ref<PageFitMode>('height'),
      readDirection: ref<ReadDirection>('LTR'),
      zoomScale: ref(1),
      onEdgeTurn: (side) => {
        turned.push(side)
        pan.cancelDrag()
      },
    })

    pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 300, clientY: 200 }))
    pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 300 - PAGED_EDGE_TURN_THRESHOLD, clientY: 200 }))
    expect(turned).toEqual(['right'])

    const click = createClickEvent(1)
    pan.handleClickCapture(click)
    expect(click.preventDefault).toHaveBeenCalledTimes(1)
    expect(click.stopPropagation).toHaveBeenCalledTimes(1)
  })

  it('updates edgePullX in real time during height-mode overscroll and snaps back below threshold', () => {
    vi.useFakeTimers()
    try {
      const el = createMockViewport({
        clientWidth: 400,
        scrollWidth: 1000,
        clientHeight: 600,
        scrollHeight: 600,
        scrollLeft: 600,
      })
      const onEdgeTurn = vi.fn()
      const pan = usePagedStagePan({
        viewport: ref(el),
        fitMode: ref<PageFitMode>('height'),
        readDirection: ref<ReadDirection>('LTR'),
        zoomScale: ref(1),
        onEdgeTurn,
      })

      pan.handlePointerDown(createPointerEvent({ type: 'pointerdown', clientX: 300, clientY: 200 }))
      pan.handlePointerMove(createPointerEvent({ type: 'pointermove', clientX: 250, clientY: 200 }))
      expect(pan.edgePullX.value).toBeLessThan(0)
      expect(pan.isPullSnapping.value).toBe(false)

      // Release below 72px threshold -> snaps back smoothly without turning page
      pan.handlePointerEnd(createPointerEvent({ type: 'pointerup', clientX: 250, clientY: 200 }))
      expect(onEdgeTurn).not.toHaveBeenCalled()
      expect(pan.edgePullX.value).toBe(0)
      expect(pan.isPullSnapping.value).toBe(true)

      vi.advanceTimersByTime(230)
      expect(pan.isPullSnapping.value).toBe(false)
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('computeHeightEdgePullOffset', () => {
  it('returns 0 before reaching an edge or when vertical drag dominates', () => {
    expect(computeHeightEdgePullOffset(200, 600, 100, 0)).toBe(0)
    expect(computeHeightEdgePullOffset(200, 600, -100, 0)).toBe(0)
    expect(computeHeightEdgePullOffset(0, 600, 80, 90)).toBe(0)
  })

  it('applies damped rubber-band pull with sign and caps at PAGED_EDGE_PULL_MAX', () => {
    const rightPull = computeHeightEdgePullOffset(0, 600, PAGED_EDGE_TURN_THRESHOLD, 0)
    const leftPull = computeHeightEdgePullOffset(600, 600, -PAGED_EDGE_TURN_THRESHOLD, 0)
    expect(rightPull).toBeGreaterThan(30)
    expect(rightPull).toBeLessThan(PAGED_EDGE_TURN_THRESHOLD)
    expect(leftPull).toBe(-rightPull)

    const extremePull = computeHeightEdgePullOffset(0, 600, 10000, 0)
    expect(extremePull).toBeLessThanOrEqual(PAGED_EDGE_PULL_MAX)
    expect(extremePull).toBeGreaterThan(100)
  })
})

describe('resolveDragSlideDirection, resolveNavigationSlideDirection & resolvePagedTransitionName', () => {
  it('maps physical drag turn side and LTR/RTL page navigation to slideLeft or slideRight', () => {
    expect(resolveDragSlideDirection('right')).toBe('slideLeft')
    expect(resolveDragSlideDirection('left')).toBe('slideRight')

    expect(resolveNavigationSlideDirection(2, 3, 'LTR')).toBe('slideLeft')
    expect(resolveNavigationSlideDirection(3, 2, 'LTR')).toBe('slideRight')
    expect(resolveNavigationSlideDirection(2, 3, 'RTL')).toBe('slideRight')
    expect(resolveNavigationSlideDirection(3, 2, 'RTL')).toBe('slideLeft')
  })

  it('prioritizes one-shot drag slide override over pageEffect and falls back to directional slide/fade/none', () => {
    expect(resolvePagedTransitionName('none', 'slideLeft', 'slideRight')).toBe('paged-slide-left')
    expect(resolvePagedTransitionName('fade', 'slideRight', 'slideLeft')).toBe('paged-slide-right')
    expect(resolvePagedTransitionName('slide', 'slideLeft', 'slideRight')).toBe('paged-slide-left')

    expect(resolvePagedTransitionName('slide', null, 'slideLeft')).toBe('paged-slide-left')
    expect(resolvePagedTransitionName('slide', null, 'slideRight')).toBe('paged-slide-right')
    expect(resolvePagedTransitionName('fade', null, 'slideLeft')).toBe('paged-fade')
    expect(resolvePagedTransitionName('none', null, 'slideLeft')).toBe('')
  })

  it('maps drag turn side to initial horizontal scroll alignment', () => {
    expect(resolveDragScrollAlign('left')).toBe('right')
    expect(resolveDragScrollAlign('right')).toBe('left')
  })
})
