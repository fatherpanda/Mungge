import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  detectIosOrIpadOs,
  initPwaInstallListeners,
  resetPwaInstallStateForTests,
  usePwaInstall,
  type BeforeInstallPromptEvent,
} from '../usePwaInstall'

function createMockWindow(options: { standalone?: boolean; isSecureContext?: boolean } = {}) {
  const listeners = new Map<string, Set<EventListener>>()
  const mediaListeners = new Map<string, Set<EventListener>>()

  const win = {
    isSecureContext: options.isSecureContext ?? true,
    addEventListener(type: string, listener: EventListener) {
      if (!listeners.has(type)) listeners.set(type, new Set())
      listeners.get(type)!.add(listener)
    },
    removeEventListener(type: string, listener: EventListener) {
      listeners.get(type)?.delete(listener)
    },
    dispatchEvent(event: Event) {
      listeners.get(event.type)?.forEach((listener) => listener(event))
      return true
    },
    matchMedia(query: string) {
      const matches = query.includes('standalone') ? Boolean(options.standalone) : false
      return {
        matches,
        media: query,
        addEventListener(type: string, listener: EventListener) {
          if (!mediaListeners.has(query + ':' + type)) mediaListeners.set(query + ':' + type, new Set())
          mediaListeners.get(query + ':' + type)!.add(listener)
        },
        removeEventListener(type: string, listener: EventListener) {
          mediaListeners.get(query + ':' + type)?.delete(listener)
        },
      }
    },
  }

  return win
}

describe('usePwaInstall', () => {
  afterEach(() => {
    resetPwaInstallStateForTests()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('captures beforeinstallprompt and handles accepted installation', async () => {
    const win = createMockWindow()
    vi.stubGlobal('window', win)
    vi.stubGlobal('navigator', { userAgent: 'Mozilla/5.0 Android Chrome', platform: 'Linux', maxTouchPoints: 5 })

    initPwaInstallListeners()
    const { canPromptInstall, isInstalled, promptInstall } = usePwaInstall()
    expect(canPromptInstall.value).toBe(false)

    const promptEvent = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      platforms: ['web'],
      prompt: vi.fn(async () => {}),
      userChoice: Promise.resolve({ outcome: 'accepted' as const, platform: 'web' }),
    }) as BeforeInstallPromptEvent

    win.dispatchEvent(promptEvent)
    expect(promptEvent.defaultPrevented).toBe(true)
    expect(canPromptInstall.value).toBe(true)

    const outcome = await promptInstall()
    expect(outcome).toBe('accepted')
    expect(promptEvent.prompt).toHaveBeenCalledTimes(1)
    expect(canPromptInstall.value).toBe(false)
    expect(isInstalled.value).toBe(true)
  })

  it('handles dismissed installation and appinstalled event', async () => {
    const win = createMockWindow()
    vi.stubGlobal('window', win)
    vi.stubGlobal('navigator', { userAgent: 'Mozilla/5.0 Android Chrome', platform: 'Linux', maxTouchPoints: 5 })

    const { canPromptInstall, isInstalled, isStandalone, promptInstall } = usePwaInstall()
    const promptEvent = Object.assign(new Event('beforeinstallprompt', { cancelable: true }), {
      platforms: ['web'],
      prompt: vi.fn(async () => {}),
      userChoice: Promise.resolve({ outcome: 'dismissed' as const, platform: 'web' }),
    }) as BeforeInstallPromptEvent

    win.dispatchEvent(promptEvent)
    expect(await promptInstall()).toBe('dismissed')
    expect(canPromptInstall.value).toBe(false)
    expect(isInstalled.value).toBe(false)

    win.dispatchEvent(new Event('appinstalled'))
    expect(isInstalled.value).toBe(true)
    expect(isStandalone.value).toBe(true)
  })

  it('detects standalone display mode and iPadOS desktop user agent', () => {
    vi.stubGlobal('window', createMockWindow({ standalone: true, isSecureContext: false }))
    vi.stubGlobal('navigator', {
      userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Safari/605.1.15',
      platform: 'MacIntel',
      maxTouchPoints: 5,
    })

    const { isStandalone, isIosOrIpadOs, isSecureContext } = usePwaInstall()
    expect(isStandalone.value).toBe(true)
    expect(isIosOrIpadOs.value).toBe(true)
    expect(isSecureContext.value).toBe(false)
    expect(detectIosOrIpadOs()).toBe(true)
  })

  it('detects navigator.standalone on iOS Safari', () => {
    vi.stubGlobal('window', createMockWindow({ standalone: false }))
    vi.stubGlobal('navigator', {
      userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)',
      platform: 'iPhone',
      maxTouchPoints: 5,
      standalone: true,
    })

    const { isStandalone, isIosOrIpadOs } = usePwaInstall()
    expect(isStandalone.value).toBe(true)
    expect(isIosOrIpadOs.value).toBe(true)
  })
})
