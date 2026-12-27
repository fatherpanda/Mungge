import { onMounted, onUnmounted, type Ref } from 'vue'
import { exitFullscreen, isDocumentFullscreen, toggleFullscreen } from '@/composables/useFullscreen'

export type StageZone = 'left' | 'center' | 'right'

export interface UseReaderInputOptions {
  isActive: Ref<boolean>
  isPopupOpen: Ref<boolean>
  isDrawerOpen: Ref<boolean>
  onJump: (end: boolean) => void
  onChapter: (next: boolean) => void
  onBookmark: () => void
  onSettings: () => void
  onContents: () => void
  onHelp: () => void
  onStepSide: (side: 'left' | 'right') => void
  onSpacePress?: (shiftKey: boolean) => void
  onToggleChrome: () => void
  onClosePopup: () => void
  onCloseDrawer: () => void
  onExitReader: () => void
  onToggleFullscreen?: () => void
}

function isEditableElement(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  const tag = target.tagName
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target.isContentEditable
}

/**
 * 만화 뷰어 키보드 단축키 및 모바일/데스크톱 좌·중·우 탭 영역 핸들러 Composable.
 * - `Escape`: 열린 팝업 → 드로어 → 뷰어 종료 순으로 우선 닫기
 * - 팝업 또는 드로어 열림 시 방향키/Space/전체화면 단축키 차단
 * - `ArrowLeft` / `ArrowRight`: 읽기 방향에 따른 페이지 이동
 * - `Space`: 다음 페이지 이동 (웹툰 모드에서는 아래로 스크롤, Shift+Space는 반대 방향)
 * - `Enter`: 상·하단 툴바 토글
 * - `f`: 전체화면 토글
 */
export function useReaderInput(options: UseReaderInputOptions) {
  function toggleBrowserFullscreen(): void {
    if (options.onToggleFullscreen) {
      options.onToggleFullscreen()
      return
    }
    void toggleFullscreen()
  }

  function handleKeydown(event: KeyboardEvent): void {
    if (!options.isActive.value || event.defaultPrevented || event.isComposing || isEditableElement(event.target)) return

    if (event.key === 'Escape') {
      event.preventDefault()
      if (isDocumentFullscreen()) {
        if (options.onToggleFullscreen) {
          options.onToggleFullscreen()
        } else {
          void exitFullscreen()
        }
        return
      }
      if (options.isPopupOpen.value) {
        options.onClosePopup()
        return
      }
      if (options.isDrawerOpen.value) {
        options.onCloseDrawer()
        return
      }
      options.onExitReader()
      return
    }

    // 팝업/드로어가 열려 있거나 입력 필드에 포커스가 있으면 뷰어 단축키 차단
    if (options.isPopupOpen.value || options.isDrawerOpen.value) return
    if (event.ctrlKey || event.metaKey || event.altKey) return

    const key = event.key.toLowerCase()
    if (key === 'arrowup' || key === 'arrowdown') {
      event.preventDefault()
      options.onSpacePress?.(key === 'arrowup')
    } else if (key === 'home' || key === 'end') {
      event.preventDefault()
      options.onJump(key === 'end')
    } else if (key === '[' || key === ']') {
      event.preventDefault()
      if (!event.repeat) options.onChapter(key === ']')
    } else if (['b', 's', 'c', '?'].includes(key)) {
      event.preventDefault()
      if (event.repeat) return
      if (key === 'b') options.onBookmark()
      if (key === 's') options.onSettings()
      if (key === 'c') options.onContents()
      if (key === '?') options.onHelp()
    } else if (event.key === 'ArrowLeft') {
      event.preventDefault()
      options.onStepSide('left')
    } else if (event.key === 'ArrowRight') {
      event.preventDefault()
      options.onStepSide('right')
    } else if (event.key === ' ' || event.code === 'Space') {
      event.preventDefault()
      options.onSpacePress?.(event.shiftKey)
    } else if (event.key === 'Enter') {
      const target = event.target
      if (target instanceof HTMLButtonElement || target instanceof HTMLAnchorElement) {
        return
      }
      event.preventDefault()
      options.onToggleChrome()
    } else if (event.key === 'f' || event.key === 'F') {
      event.preventDefault()
      toggleBrowserFullscreen()
    }
  }

  function handleStageZone(zone: StageZone): void {
    if (options.isPopupOpen.value || options.isDrawerOpen.value) {
      return
    }
    if (zone === 'center') {
      options.onToggleChrome()
      return
    }
    options.onStepSide(zone)
  }

  onMounted(() => {
    window.addEventListener('keydown', handleKeydown)
  })

  onUnmounted(() => {
    window.removeEventListener('keydown', handleKeydown)
  })

  return {
    handleStageZone,
    toggleBrowserFullscreen,
  }
}
