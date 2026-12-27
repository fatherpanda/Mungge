import { computed, ref } from 'vue'

export interface BeforeInstallPromptEvent extends Event {
  readonly platforms: string[]
  readonly userChoice: Promise<{ outcome: 'accepted' | 'dismissed'; platform: string }>
  prompt(): Promise<void>
}

interface NavigatorWithStandalone extends Navigator {
  standalone?: boolean
}

const deferredPrompt = ref<BeforeInstallPromptEvent | null>(null)
const isStandaloneMode = ref(false)
const isInstalledFlag = ref(false)
const isIosOrIpadOs = ref(false)
const isSecureContextRef = ref(true)

let initialized = false
let standaloneMediaQuery: MediaQueryList | null = null
let fullscreenMediaQuery: MediaQueryList | null = null
let serviceWorkerRegistered = false

export function detectIosOrIpadOs(): boolean {
  if (typeof navigator === 'undefined') return false
  const ua = navigator.userAgent || ''
  if (/iPhone|iPad|iPod/i.test(ua)) return true
  // iPadOS 13+ Safari reports a desktop Macintosh user agent with multi-touch support.
  return navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1
}

function checkStandaloneDisplayMode(): boolean {
  if (typeof window === 'undefined') return false
  const nav = typeof navigator !== 'undefined' ? (navigator as NavigatorWithStandalone) : null
  if (nav?.standalone === true) return true
  if (typeof window.matchMedia === 'function') {
    return (
      window.matchMedia('(display-mode: standalone)').matches ||
      window.matchMedia('(display-mode: fullscreen)').matches
    )
  }
  return false
}

function syncEnvironmentState(): void {
  isStandaloneMode.value = checkStandaloneDisplayMode()
  isIosOrIpadOs.value = detectIosOrIpadOs()
  isSecureContextRef.value = typeof window === 'undefined' ? true : window.isSecureContext !== false
}

function handleBeforeInstallPrompt(event: Event): void {
  event.preventDefault()
  deferredPrompt.value = event as BeforeInstallPromptEvent
}

function handleAppInstalled(): void {
  deferredPrompt.value = null
  isInstalledFlag.value = true
  isStandaloneMode.value = true
}

function handleDisplayModeChange(): void {
  isStandaloneMode.value = checkStandaloneDisplayMode()
}

export function initPwaInstallListeners(): void {
  if (typeof window === 'undefined') return
  syncEnvironmentState()
  if (initialized) return
  initialized = true

  window.addEventListener('beforeinstallprompt', handleBeforeInstallPrompt)
  window.addEventListener('appinstalled', handleAppInstalled)

  if (typeof window.matchMedia === 'function') {
    standaloneMediaQuery = window.matchMedia('(display-mode: standalone)')
    fullscreenMediaQuery = window.matchMedia('(display-mode: fullscreen)')
    standaloneMediaQuery.addEventListener?.('change', handleDisplayModeChange)
    fullscreenMediaQuery.addEventListener?.('change', handleDisplayModeChange)
  }
}

export function registerServiceWorker(): void {
  if (serviceWorkerRegistered || typeof window === 'undefined' || typeof navigator === 'undefined') return
  if (!('serviceWorker' in navigator) || !window.isSecureContext) return
  serviceWorkerRegistered = true

  const register = () => {
    void navigator.serviceWorker.register('/sw.js', { scope: '/' }).catch(() => {})
  }

  if (document.readyState === 'complete') {
    register()
  } else {
    window.addEventListener('load', register, { once: true })
  }
}

export async function promptInstall(): Promise<'accepted' | 'dismissed' | 'unavailable'> {
  const promptEvent = deferredPrompt.value
  if (!promptEvent) return 'unavailable'
  deferredPrompt.value = null
  try {
    await promptEvent.prompt()
    const choice = await promptEvent.userChoice
    if (choice.outcome === 'accepted') {
      isInstalledFlag.value = true
    }
    return choice.outcome
  } catch {
    return 'unavailable'
  }
}

const isStandalone = computed(() => isStandaloneMode.value)
const isInstalled = computed(() => isInstalledFlag.value || isStandaloneMode.value)
const canPromptInstall = computed(() => deferredPrompt.value !== null && !isInstalled.value)

/**
 * PWA 홈 화면 설치 이벤트(`beforeinstallprompt`, `appinstalled`) 및
 * 태블릿/iPadOS/standalone 실행 환경을 추적하는 Composable.
 */
export function usePwaInstall() {
  initPwaInstallListeners()

  return {
    isStandalone,
    isInstalled,
    canPromptInstall,
    isIosOrIpadOs,
    isSecureContext: isSecureContextRef,
    promptInstall,
  }
}

export function resetPwaInstallStateForTests(): void {
  if (typeof window !== 'undefined') {
    window.removeEventListener('beforeinstallprompt', handleBeforeInstallPrompt)
    window.removeEventListener('appinstalled', handleAppInstalled)
  }
  standaloneMediaQuery?.removeEventListener?.('change', handleDisplayModeChange)
  fullscreenMediaQuery?.removeEventListener?.('change', handleDisplayModeChange)
  standaloneMediaQuery = null
  fullscreenMediaQuery = null
  deferredPrompt.value = null
  isStandaloneMode.value = false
  isInstalledFlag.value = false
  isIosOrIpadOs.value = false
  isSecureContextRef.value = true
  initialized = false
  serviceWorkerRegistered = false
}
