import { nextTick, onUnmounted, watch, type Ref } from 'vue'

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'area[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  'iframe',
  'object',
  'embed',
  '[contenteditable]:not([contenteditable="false"])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

type MaybeGetter<T> = Ref<T> | (() => T)

export interface UseModalFocusTrapOptions {
  containerRef: Ref<HTMLElement | null>
  isOpen: MaybeGetter<boolean>
  onEscape?: () => void
  /** 중첩 모달이 상위에 열려 있을 때 하위 트랩의 키보드 처리를 잠시 멈춤 */
  paused?: MaybeGetter<boolean>
}

function resolveValue<T>(source: MaybeGetter<T>): T {
  return typeof source === 'function' ? source() : source.value
}

function isElementVisible(el: HTMLElement): boolean {
  if (el.hasAttribute('hidden') || el.getAttribute('aria-hidden') === 'true') {
    return false
  }
  if (el.closest('[hidden], [inert]')) {
    return false
  }
  if (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') {
    const style = window.getComputedStyle(el)
    if (style.display === 'none' || style.visibility === 'hidden') {
      return false
    }
  }
  return true
}

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  const candidates = Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR))
  return candidates.filter((el) => isElementVisible(el))
}

/**
 * 모달 및 드로어용 공통 접근성 포커스 트랩 Composable.
 * - 열림 시 이전 포커스 요소(`previousActiveElement`)를 저장하고 컨테이너 내부 첫 포커스 가능 요소(또는 컨테이너)로 포커스 이동
 * - `Tab` / `Shift+Tab` 순환 포커스 트랩
 * - `Escape` 키 입력 시 `onEscape` 호출 (상위 `window` 핸들러 중복 실행 방지를 위해 전파 중단)
 * - 닫힘 시 이전 트리거 요소로 포커스 복원
 */
export function useModalFocusTrap(options: UseModalFocusTrapOptions): void {
  let previousActiveElement: HTMLElement | null = null
  let listenerAttached = false

  function handleKeydown(event: KeyboardEvent): void {
    if (!resolveValue(options.isOpen)) return
    if (options.paused && resolveValue(options.paused)) return

    if (event.key === 'Escape') {
      if (options.onEscape) {
        event.preventDefault()
        event.stopPropagation()
        options.onEscape()
      }
      return
    }

    if (event.key !== 'Tab') return

    const container = options.containerRef.value
    if (!container) return

    const focusables = getFocusableElements(container)
    if (focusables.length === 0) {
      event.preventDefault()
      if (!container.hasAttribute('tabindex')) {
        container.setAttribute('tabindex', '-1')
      }
      container.focus()
      return
    }

    const first = focusables[0]
    const last = focusables[focusables.length - 1]
    const active = typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null

    if (event.shiftKey) {
      if (!active || active === first || !container.contains(active)) {
        event.preventDefault()
        last.focus()
      }
    } else if (!active || active === last || !container.contains(active)) {
      event.preventDefault()
      first.focus()
    }
  }

  function attachListener(): void {
    if (listenerAttached || typeof document === 'undefined') return
    document.addEventListener('keydown', handleKeydown)
    listenerAttached = true
  }

  function detachListener(): void {
    if (!listenerAttached || typeof document === 'undefined') return
    document.removeEventListener('keydown', handleKeydown)
    listenerAttached = false
  }

  function focusInitialElement(): void {
    const container = options.containerRef.value
    if (!container) return

    const active = typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null
    if (active && container.contains(active)) return

    const focusables = getFocusableElements(container)
    if (focusables.length > 0) {
      focusables[0].focus()
      return
    }

    if (!container.hasAttribute('tabindex')) {
      container.setAttribute('tabindex', '-1')
    }
    container.focus()
  }

  function restorePreviousFocus(): void {
    const target = previousActiveElement
    previousActiveElement = null
    if (target && target.isConnected) {
      target.focus()
    }
  }

  watch(
    () => resolveValue(options.isOpen),
    async (open, prevOpen) => {
      if (open) {
        if (!prevOpen && typeof document !== 'undefined') {
          previousActiveElement =
            document.activeElement instanceof HTMLElement ? document.activeElement : null
        }
        attachListener()
        await nextTick()
        if (resolveValue(options.isOpen) && !(options.paused && resolveValue(options.paused))) {
          focusInitialElement()
        }
      } else {
        detachListener()
        if (prevOpen) {
          await nextTick()
          restorePreviousFocus()
        }
      }
    },
    { immediate: true },
  )

  onUnmounted(() => {
    detachListener()
    previousActiveElement = null
  })
}
