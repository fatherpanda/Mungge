import { ref, type Ref } from 'vue'
import type { PageEffect, PageFitMode, ReadDirection } from '@/types/models'

export const PAGED_PAN_DRAG_THRESHOLD = 6
export const PAGED_EDGE_TURN_THRESHOLD = 72
export const PAGED_EDGE_PULL_MAX = 140
export const PAGED_ZOOM_MIN = 1
export const PAGED_ZOOM_MAX = 3
export const PAGED_ZOOM_ACTIVE_THRESHOLD = 1.05
const EDGE_EPSILON = 1
const PULL_SNAP_DURATION_MS = 220
const WHEEL_ZOOM_SENSITIVITY = 0.002
const WHEEL_ZOOM_MAX_DELTA = 300
const WHEEL_ZOOM_SNAP_EPSILON = 1.02
const WHEEL_LINE_HEIGHT_PX = 16
const WHEEL_PAGE_HEIGHT_PX = 400

export type PagedEdgeTurnSide = 'left' | 'right'
export type PagedScrollAlign = 'left' | 'right'
export type PagedDragSlideDirection = 'slideLeft' | 'slideRight'
export type PagedTransitionName = 'paged-slide-left' | 'paged-slide-right' | 'paged-fade' | ''

export interface UsePagedStagePanOptions {
  viewport: Ref<HTMLElement | null>
  fitMode: Ref<PageFitMode>
  readDirection: Ref<ReadDirection>
  zoomScale: Ref<number>
  panX?: Ref<number>
  panY?: Ref<number>
  onUserScroll?: () => void
  onEdgeTurn?: (side: PagedEdgeTurnSide) => void
}

interface ActivePointerDrag {
  id: number
  pointerType: string
  mode: 'scroll' | 'zoom'
  startX: number
  startY: number
  scrollLeft: number
  scrollTop: number
  startPanX: number
  startPanY: number
  captureTarget: Element | null
}

/**
 * 현재 맞춤 모드에서 뷰포트가 실제로 스크롤 가능한지 판별합니다.
 */
export function canPanViewport(el: HTMLElement | null, fitMode: PageFitMode): boolean {
  if (!el) return false
  if (fitMode === 'height') {
    return el.scrollWidth > el.clientWidth + 1
  }
  if (fitMode === 'width') {
    return el.scrollHeight > el.clientHeight + 1
  }
  return false
}

/**
 * Ctrl/Cmd + 마우스 휠(또는 트랙패드 핀치) 입력을 부드러운 줌 배율(1.0x~3.0x)로 변환합니다.
 */
export function computeWheelZoomScale(
  currentScale: number,
  deltaY: number,
  deltaMode = 0,
): number {
  const clampedCurrent = Math.min(PAGED_ZOOM_MAX, Math.max(PAGED_ZOOM_MIN, currentScale))
  if (!Number.isFinite(deltaY) || deltaY === 0) return clampedCurrent

  const unitMultiplier =
    deltaMode === 1 ? WHEEL_LINE_HEIGHT_PX : deltaMode === 2 ? WHEEL_PAGE_HEIGHT_PX : 1
  const normalizedDelta = Math.max(
    -WHEEL_ZOOM_MAX_DELTA,
    Math.min(WHEEL_ZOOM_MAX_DELTA, deltaY * unitMultiplier),
  )
  const rawNext = clampedCurrent * Math.exp(-normalizedDelta * WHEEL_ZOOM_SENSITIVITY)
  const clampedNext = Math.min(PAGED_ZOOM_MAX, Math.max(PAGED_ZOOM_MIN, rawNext))
  if (clampedNext <= WHEEL_ZOOM_SNAP_EPSILON) return PAGED_ZOOM_MIN
  return Math.round(clampedNext * 1000) / 1000
}

export function canWheelPanViewport(
  el: HTMLElement | null,
  fitMode: PageFitMode,
  event: Pick<WheelEvent, 'deltaX' | 'deltaY' | 'shiftKey' | 'ctrlKey'> & { metaKey?: boolean },
): boolean {
  if (!el || event.ctrlKey || event.metaKey || !canPanViewport(el, fitMode)) return false

  const horizontal = fitMode === 'height'
  const shiftToHorizontal = event.shiftKey && event.deltaX === 0
  const delta = horizontal
    ? (shiftToHorizontal ? event.deltaY : event.deltaX)
    : (shiftToHorizontal ? 0 : event.deltaY)
  const offset = horizontal ? el.scrollLeft : el.scrollTop
  const maxOffset = horizontal ? el.scrollWidth - el.clientWidth : el.scrollHeight - el.clientHeight
  return delta < 0 ? offset > 0 : delta > 0 && offset < maxOffset
}

/**
 * 맞춤 모드와 읽기 방향(또는 드래그 진입 방향 오버라이드)에 맞게 책 모드 뷰포트의 초기 스크롤 위치를 정렬합니다.
 * - screen / width: 좌상단(0, 0)
 * - height: `edgeAlign`이 지정되면 해당 끝(`'left'`=0, `'right'`=우측 끝)으로 정렬하고,
 *   지정되지 않으면 읽기 방향(LTR=좌측 끝, RTL=우측 끝)을 따릅니다.
 */
export function resetScrollPosition(
  el: HTMLElement | null,
  fitMode: PageFitMode,
  readDirection: ReadDirection,
  edgeAlign: PagedScrollAlign | null = null,
): void {
  if (!el) return
  el.scrollTop = 0
  if (fitMode === 'height') {
    const align: PagedScrollAlign = edgeAlign ?? (readDirection === 'RTL' ? 'right' : 'left')
    el.scrollLeft = align === 'right' ? Math.max(0, el.scrollWidth - el.clientWidth) : 0
    return
  }
  el.scrollLeft = 0
}

/**
 * 세로 맞춤 모드에서 드래그로 페이지를 넘길 때 새 페이지의 초기 스크롤 끝을 결정합니다.
 * - `'left'`(왼쪽에서 오른쪽으로 드래그 `→`, 왼쪽 페이지가 들어옴): 우측 끝(`'right'`)부터 시작
 * - `'right'`(오른쪽에서 왼쪽으로 드래그 `←`, 오른쪽 페이지가 들어옴): 좌측 끝(`'left'`)부터 시작
 */
export function resolveDragScrollAlign(side: PagedEdgeTurnSide): PagedScrollAlign {
  return side === 'left' ? 'right' : 'left'
}

/**
 * 세로 맞춤 모드에서 좌/우 스크롤 끝을 넘어 임계값 이상 드래그했는지 판별합니다.
 * - `'left'`: 좌측 끝을 넘어 오른쪽으로 당김 (LTR 이전 / RTL 다음)
 * - `'right'`: 우측 끝을 넘어 왼쪽으로 당김 (LTR 다음 / RTL 이전)
 */
export function computeHeightEdgeOverscrollSide(
  startScrollLeft: number,
  maxScrollLeft: number,
  dx: number,
  dy: number,
): PagedEdgeTurnSide | null {
  if (Math.abs(dx) <= Math.abs(dy) * 1.2) return null

  const clampedMax = Math.max(0, maxScrollLeft)
  if (clampedMax <= EDGE_EPSILON) {
    if (dx >= PAGED_EDGE_TURN_THRESHOLD) return 'left'
    if (-dx >= PAGED_EDGE_TURN_THRESHOLD) return 'right'
    return null
  }

  const effectiveStart =
    startScrollLeft <= EDGE_EPSILON
      ? 0
      : startScrollLeft >= clampedMax - EDGE_EPSILON
        ? clampedMax
        : startScrollLeft
  const targetScrollLeft = effectiveStart - dx

  if (-targetScrollLeft >= PAGED_EDGE_TURN_THRESHOLD) return 'left'
  if (targetScrollLeft - clampedMax >= PAGED_EDGE_TURN_THRESHOLD) return 'right'
  return null
}

/**
 * 세로 맞춤 모드에서 좌/우 스크롤 끝을 넘어 드래그할 때 실시간 러버밴드 당김 오프셋(px)을 계산합니다.
 * - 양수: 좌측 끝을 넘어 오른쪽으로 당김
 * - 음수: 우측 끝을 넘어 왼쪽으로 당김
 */
export function computeHeightEdgePullOffset(
  startScrollLeft: number,
  maxScrollLeft: number,
  dx: number,
  dy: number,
): number {
  if (Math.abs(dx) <= Math.abs(dy) * 1.2) return 0

  const clampedMax = Math.max(0, maxScrollLeft)
  let overscroll = 0
  if (clampedMax <= EDGE_EPSILON) {
    overscroll = dx
  } else {
    const effectiveStart =
      startScrollLeft <= EDGE_EPSILON
        ? 0
        : startScrollLeft >= clampedMax - EDGE_EPSILON
          ? clampedMax
          : startScrollLeft
    const targetScrollLeft = effectiveStart - dx
    if (targetScrollLeft < 0) {
      overscroll = -targetScrollLeft
    } else if (targetScrollLeft > clampedMax) {
      overscroll = -(targetScrollLeft - clampedMax)
    }
  }

  if (overscroll === 0) return 0
  const abs = Math.abs(overscroll)
  const damped = Math.min(
    PAGED_EDGE_PULL_MAX,
    Math.round((PAGED_EDGE_PULL_MAX * abs) / (PAGED_EDGE_PULL_MAX + abs * 0.85)),
  )
  return Math.sign(overscroll) * damped
}

/**
 * 드래그/스와이프 전환 방향(`side`)을 물리적 슬라이드 애니메이션 방향으로 매핑합니다.
 * - `'right'`(왼쪽으로 당겨 오른쪽 너머 페이지로 이동): `'slideLeft'`
 * - `'left'`(오른쪽으로 당겨 왼쪽 너머 페이지로 이동): `'slideRight'`
 */
export function resolveDragSlideDirection(side: PagedEdgeTurnSide): PagedDragSlideDirection {
  return side === 'right' ? 'slideLeft' : 'slideRight'
}

/**
 * 일반 페이지 이동(클릭·키보드·슬라이더 등)의 이전/다음 페이지 번호와 읽기 방향을
 * 물리적 슬라이드 방향으로 매핑합니다.
 */
export function resolveNavigationSlideDirection(
  prevPage: number,
  nextPage: number,
  readDirection: ReadDirection,
): PagedDragSlideDirection {
  const isForward = nextPage > prevPage
  if (readDirection === 'RTL') {
    return isForward ? 'slideRight' : 'slideLeft'
  }
  return isForward ? 'slideLeft' : 'slideRight'
}

/**
 * 책 모드 Vue `<Transition>` 이름을 결정합니다.
 * 드래그 1회 전환 오버라이드(`dragSlideOverride`)가 있으면 `pageEffect` 설정과 무관하게 우선 적용합니다.
 */
export function resolvePagedTransitionName(
  pageEffect: PageEffect,
  dragSlideOverride: PagedDragSlideDirection | null,
  lastSlideDirection: PagedDragSlideDirection,
): PagedTransitionName {
  if (dragSlideOverride === 'slideLeft') return 'paged-slide-left'
  if (dragSlideOverride === 'slideRight') return 'paged-slide-right'
  if (pageEffect === 'slide') {
    return lastSlideDirection === 'slideLeft' ? 'paged-slide-left' : 'paged-slide-right'
  }
  if (pageEffect === 'fade') return 'paged-fade'
  return ''
}

/**
 * 책 모드에서 마우스·펜 드래그와 세로 맞춤의 터치 패닝을 처리합니다.
 */
export function usePagedStagePan(options: UsePagedStagePanOptions) {
  const isDragging = ref(false)
  const isScrollable = ref(false)
  const edgePullX = ref(0)
  const isPullSnapping = ref(false)
  let pointerDrag: ActivePointerDrag | null = null
  let suppressClick = false
  let pullSnapTimer: ReturnType<typeof setTimeout> | null = null

  function clearPullSnapTimer(): void {
    if (pullSnapTimer !== null) {
      clearTimeout(pullSnapTimer)
      pullSnapTimer = null
    }
  }

  function clearEdgePull(): void {
    clearPullSnapTimer()
    isPullSnapping.value = false
    edgePullX.value = 0
  }

  function snapBackEdgePull(): void {
    clearPullSnapTimer()
    if (edgePullX.value === 0) {
      isPullSnapping.value = false
      return
    }
    isPullSnapping.value = true
    edgePullX.value = 0
    pullSnapTimer = setTimeout(() => {
      pullSnapTimer = null
      isPullSnapping.value = false
    }, PULL_SNAP_DURATION_MS)
  }

  function syncScrollable(): boolean {
    const zoomedPan =
      options.zoomScale.value > PAGED_ZOOM_ACTIVE_THRESHOLD &&
      Boolean(options.panX && options.panY)
    const scrollable =
      zoomedPan ||
      (options.zoomScale.value <= PAGED_ZOOM_ACTIVE_THRESHOLD &&
        canPanViewport(options.viewport.value, options.fitMode.value))
    isScrollable.value = scrollable
    return scrollable
  }

  function handlePointerDown(event: PointerEvent): void {
    const isZoomed = options.zoomScale.value > PAGED_ZOOM_ACTIVE_THRESHOLD
    if (isZoomed) {
      if (event.pointerType !== 'mouse' && event.pointerType !== 'pen') return
      if (!event.isPrimary || event.button !== 0) return
      if (!options.panX || !options.panY) return
      const el = options.viewport.value
      if (!el) return

      isScrollable.value = true
      suppressClick = false
      clearEdgePull()
      const targetButton =
        typeof Element !== 'undefined' && event.target instanceof Element
          ? event.target.closest('button')
          : null
      const captureTarget = targetButton ?? el
      pointerDrag = {
        id: event.pointerId,
        pointerType: event.pointerType,
        mode: 'zoom',
        startX: event.clientX,
        startY: event.clientY,
        scrollLeft: el.scrollLeft,
        scrollTop: el.scrollTop,
        startPanX: options.panX.value,
        startPanY: options.panY.value,
        captureTarget,
      }
      captureTarget.setPointerCapture?.(event.pointerId)
      return
    }

    const isHeightTouch = event.pointerType === 'touch' && options.fitMode.value === 'height'
    if (!isHeightTouch && event.pointerType !== 'mouse' && event.pointerType !== 'pen') return
    if (!event.isPrimary || event.button !== 0) return

    const el = options.viewport.value
    const canPan = canPanViewport(el, options.fitMode.value)
    const canEdgeTurn = options.fitMode.value === 'height' && Boolean(options.onEdgeTurn)
    if (!el || (!canPan && !canEdgeTurn)) {
      isScrollable.value = false
      return
    }

    isScrollable.value = canPan
    suppressClick = false
    clearEdgePull()
    const targetButton =
      typeof Element !== 'undefined' && event.target instanceof Element
        ? event.target.closest('button')
        : null
    const captureTarget = targetButton ?? el
    pointerDrag = {
      id: event.pointerId,
      pointerType: event.pointerType,
      mode: 'scroll',
      startX: event.clientX,
      startY: event.clientY,
      scrollLeft: el.scrollLeft,
      scrollTop: el.scrollTop,
      startPanX: 0,
      startPanY: 0,
      captureTarget,
    }
    captureTarget.setPointerCapture?.(event.pointerId)
  }

  function handlePointerMove(event: PointerEvent): void {
    const el = options.viewport.value
    if (!el || pointerDrag?.id !== event.pointerId) return

    const dx = event.clientX - pointerDrag.startX
    const dy = event.clientY - pointerDrag.startY
    if (!isDragging.value && Math.hypot(dx, dy) < PAGED_PAN_DRAG_THRESHOLD) return
    if (
      !isDragging.value &&
      pointerDrag.mode === 'scroll' &&
      pointerDrag.pointerType === 'touch' &&
      Math.abs(dx) <= Math.abs(dy) * 1.2
    ) return

    isDragging.value = true
    if (pointerDrag.mode === 'zoom') {
      if (options.panX && options.panY) {
        options.panX.value = pointerDrag.startPanX + dx
        options.panY.value = pointerDrag.startPanY + dy
      }
      return
    }

    options.onUserScroll?.()

    if (options.fitMode.value === 'height') {
      const maxScrollLeft = Math.max(0, el.scrollWidth - el.clientWidth)
      if (maxScrollLeft > EDGE_EPSILON) {
        el.scrollLeft = Math.min(maxScrollLeft, Math.max(0, pointerDrag.scrollLeft - dx))
      }
      edgePullX.value = options.onEdgeTurn
        ? computeHeightEdgePullOffset(pointerDrag.scrollLeft, maxScrollLeft, dx, dy)
        : 0
    } else if (options.fitMode.value === 'width') {
      el.scrollTop = pointerDrag.scrollTop - dy
    }
  }

  function handlePointerEnd(event: PointerEvent): void {
    if (pointerDrag?.id !== event.pointerId) return
    const activeDrag = pointerDrag
    const wasDragging = isDragging.value
    suppressClick = wasDragging
    isDragging.value = false
    if (activeDrag.captureTarget?.hasPointerCapture?.(event.pointerId)) {
      activeDrag.captureTarget.releasePointerCapture?.(event.pointerId)
    }
    pointerDrag = null

    let turned = false
    if (
      wasDragging &&
      activeDrag.mode === 'scroll' &&
      event.type === 'pointerup' &&
      options.fitMode.value === 'height' &&
      options.zoomScale.value <= PAGED_ZOOM_ACTIVE_THRESHOLD &&
      options.onEdgeTurn
    ) {
      const el = options.viewport.value
      if (el) {
        const maxScrollLeft = Math.max(0, el.scrollWidth - el.clientWidth)
        const dx = event.clientX - activeDrag.startX
        const dy = event.clientY - activeDrag.startY
        const side = computeHeightEdgeOverscrollSide(activeDrag.scrollLeft, maxScrollLeft, dx, dy)
        if (side) {
          turned = true
          options.onEdgeTurn(side)
        }
      }
    }

    if (!turned && edgePullX.value !== 0) {
      snapBackEdgePull()
    }
  }

  function handleClickCapture(event: MouseEvent): void {
    if (!suppressClick || event.detail === 0) return
    suppressClick = false
    event.preventDefault()
    event.stopPropagation()
  }

  function resetScroll(edgeAlign: PagedScrollAlign | null = null): void {
    resetScrollPosition(options.viewport.value, options.fitMode.value, options.readDirection.value, edgeAlign)
    syncScrollable()
  }

  function cancelDrag(): void {
    pointerDrag = null
    isDragging.value = false
  }

  return {
    isDragging,
    isScrollable,
    edgePullX,
    isPullSnapping,
    syncScrollable,
    handlePointerDown,
    handlePointerMove,
    handlePointerEnd,
    handleClickCapture,
    resetScroll,
    cancelDrag,
    clearEdgePull,
    snapBackEdgePull,
  }
}
