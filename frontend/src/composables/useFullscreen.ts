import { onMounted, onUnmounted, ref } from 'vue'

interface WebkitDocument extends Document {
  webkitFullscreenElement?: Element | null
  webkitFullscreenEnabled?: boolean
  webkitExitFullscreen?: () => Promise<void> | void
}

interface WebkitHTMLElement extends HTMLElement {
  webkitRequestFullscreen?: () => Promise<void> | void
}

const isFullscreen = ref(false)
const isSupported = ref(false)
let listenerRefCount = 0

function getDocument(): WebkitDocument | null {
  return typeof document !== 'undefined' ? (document as WebkitDocument) : null
}

function getFullscreenElement(doc: WebkitDocument): Element | null {
  return doc.fullscreenElement ?? doc.webkitFullscreenElement ?? null
}

function detectFullscreenSupport(doc: WebkitDocument): boolean {
  const root = doc.documentElement as WebkitHTMLElement | null
  if (!root) return false
  const hasRequest =
    typeof root.requestFullscreen === 'function' ||
    typeof root.webkitRequestFullscreen === 'function'
  if (!hasRequest) return false
  if (typeof doc.fullscreenEnabled === 'boolean') return doc.fullscreenEnabled
  if (typeof doc.webkitFullscreenEnabled === 'boolean') return doc.webkitFullscreenEnabled
  return true
}

export function isDocumentFullscreen(): boolean {
  const doc = getDocument()
  return doc ? getFullscreenElement(doc) !== null : false
}

export function syncFullscreenState(): void {
  const doc = getDocument()
  if (!doc) {
    isFullscreen.value = false
    isSupported.value = false
    return
  }
  isFullscreen.value = getFullscreenElement(doc) !== null
  isSupported.value = detectFullscreenSupport(doc)
}

function handleFullscreenChange(): void {
  syncFullscreenState()
}

function attachListeners(): void {
  const doc = getDocument()
  if (!doc) return
  if (listenerRefCount === 0) {
    doc.addEventListener('fullscreenchange', handleFullscreenChange)
    doc.addEventListener('webkitfullscreenchange', handleFullscreenChange)
  }
  listenerRefCount += 1
  syncFullscreenState()
}

function detachListeners(): void {
  const doc = getDocument()
  if (!doc) return
  listenerRefCount = Math.max(0, listenerRefCount - 1)
  if (listenerRefCount === 0) {
    doc.removeEventListener('fullscreenchange', handleFullscreenChange)
    doc.removeEventListener('webkitfullscreenchange', handleFullscreenChange)
  }
}

export async function enterFullscreen(): Promise<boolean> {
  const doc = getDocument()
  if (!doc || !detectFullscreenSupport(doc)) {
    syncFullscreenState()
    return false
  }
  const root = doc.documentElement as WebkitHTMLElement
  try {
    if (typeof root.requestFullscreen === 'function') {
      await root.requestFullscreen()
    } else if (typeof root.webkitRequestFullscreen === 'function') {
      await root.webkitRequestFullscreen()
    } else {
      return false
    }
    syncFullscreenState()
    return true
  } catch {
    syncFullscreenState()
    return false
  }
}

export async function exitFullscreen(): Promise<boolean> {
  const doc = getDocument()
  if (!doc) return false
  if (!getFullscreenElement(doc)) {
    syncFullscreenState()
    return true
  }
  try {
    if (typeof doc.exitFullscreen === 'function') {
      await doc.exitFullscreen()
    } else if (typeof doc.webkitExitFullscreen === 'function') {
      await doc.webkitExitFullscreen()
    } else {
      return false
    }
    syncFullscreenState()
    return true
  } catch {
    syncFullscreenState()
    return false
  }
}

export async function toggleFullscreen(): Promise<boolean> {
  if (isDocumentFullscreen()) {
    return exitFullscreen()
  }
  return enterFullscreen()
}

/**
 * 표준 및 WebKit 접두사 Fullscreen API를 래핑해 컴포넌트 간 상태를 공유한다.
 * 반드시 클릭/탭/키 입력 등 사용자 제스처 핸들러 내부에서만 호출한다.
 */
export function useFullscreen() {
  onMounted(() => {
    attachListeners()
  })

  onUnmounted(() => {
    detachListeners()
  })

  return {
    isFullscreen,
    isSupported,
    enterFullscreen,
    exitFullscreen,
    toggleFullscreen,
  }
}

export function resetFullscreenStateForTests(): void {
  const doc = getDocument()
  if (doc) {
    doc.removeEventListener('fullscreenchange', handleFullscreenChange)
    doc.removeEventListener('webkitfullscreenchange', handleFullscreenChange)
  }
  listenerRefCount = 0
  isFullscreen.value = false
  isSupported.value = false
}
