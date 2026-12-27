import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  enterFullscreen,
  exitFullscreen,
  resetFullscreenStateForTests,
  syncFullscreenState,
  toggleFullscreen,
  useFullscreen,
} from '../useFullscreen'

function createMockDocument() {
  const listeners = new Map<string, Set<EventListener>>()
  const root: Record<string, unknown> = {}
  const dispatchEvent = (event: Event) => {
    listeners.get(event.type)?.forEach((listener) => listener(event))
    return true
  }
  const doc: Record<string, unknown> = {
    documentElement: root,
    fullscreenElement: null,
    fullscreenEnabled: undefined,
    webkitFullscreenElement: null,
    webkitFullscreenEnabled: undefined,
    addEventListener(type: string, listener: EventListener) {
      if (!listeners.has(type)) listeners.set(type, new Set())
      listeners.get(type)!.add(listener)
    },
    removeEventListener(type: string, listener: EventListener) {
      listeners.get(type)?.delete(listener)
    },
    dispatchEvent,
  }
  return { doc, root, listeners, dispatchEvent }
}

describe('useFullscreen', () => {
  afterEach(() => {
    resetFullscreenStateForTests()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('toggles standard Fullscreen API and syncs on fullscreenchange', async () => {
    const { doc, root, dispatchEvent } = createMockDocument()
    doc.fullscreenEnabled = true
    const requestFullscreen = vi.fn(async () => {
      doc.fullscreenElement = root
      dispatchEvent(new Event('fullscreenchange'))
    })
    const exitFullscreenMock = vi.fn(async () => {
      doc.fullscreenElement = null
      dispatchEvent(new Event('fullscreenchange'))
    })
    root.requestFullscreen = requestFullscreen
    doc.exitFullscreen = exitFullscreenMock
    vi.stubGlobal('document', doc)

    const { isFullscreen, isSupported } = useFullscreen()
    syncFullscreenState()

    expect(isSupported.value).toBe(true)
    expect(isFullscreen.value).toBe(false)

    expect(await toggleFullscreen()).toBe(true)
    expect(requestFullscreen).toHaveBeenCalledTimes(1)
    expect(isFullscreen.value).toBe(true)

    expect(await toggleFullscreen()).toBe(true)
    expect(exitFullscreenMock).toHaveBeenCalledTimes(1)
    expect(isFullscreen.value).toBe(false)
  })

  it('falls back to webkit-prefixed APIs for Safari and iPadOS', async () => {
    const { doc, root, dispatchEvent } = createMockDocument()
    doc.webkitFullscreenEnabled = true
    const webkitRequest = vi.fn(async () => {
      doc.webkitFullscreenElement = root
      dispatchEvent(new Event('webkitfullscreenchange'))
    })
    const webkitExit = vi.fn(async () => {
      doc.webkitFullscreenElement = null
      dispatchEvent(new Event('webkitfullscreenchange'))
    })
    root.webkitRequestFullscreen = webkitRequest
    doc.webkitExitFullscreen = webkitExit
    vi.stubGlobal('document', doc)

    const { isFullscreen, isSupported } = useFullscreen()
    syncFullscreenState()

    expect(isSupported.value).toBe(true)
    expect(await enterFullscreen()).toBe(true)
    expect(webkitRequest).toHaveBeenCalledTimes(1)
    expect(isFullscreen.value).toBe(true)

    expect(await exitFullscreen()).toBe(true)
    expect(webkitExit).toHaveBeenCalledTimes(1)
    expect(isFullscreen.value).toBe(false)
  })

  it('reports unsupported when no fullscreen API or disabled', async () => {
    const { doc } = createMockDocument()
    doc.fullscreenEnabled = false
    vi.stubGlobal('document', doc)

    const { isFullscreen, isSupported } = useFullscreen()
    syncFullscreenState()

    expect(isSupported.value).toBe(false)
    expect(await toggleFullscreen()).toBe(false)
    expect(isFullscreen.value).toBe(false)
  })

  it('returns false when requestFullscreen rejects', async () => {
    const { doc, root } = createMockDocument()
    doc.fullscreenEnabled = true
    root.requestFullscreen = vi.fn(async () => {
      throw new Error('denied')
    })
    vi.stubGlobal('document', doc)

    syncFullscreenState()
    expect(await enterFullscreen()).toBe(false)
  })
})
