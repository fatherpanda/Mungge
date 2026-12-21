import { getCurrentScope, onScopeDispose, readonly, ref } from 'vue'

export type SseEventName =
  | 'ingest.scan.completed'
  | 'chapter.download.progress'
  | 'backup.completed'
  | 'ping'
  | (string & {})

export type SseEventHandler = (data: unknown, event: MessageEvent) => void

export interface UseSseEventsOptions {
  url?: string
  withCredentials?: boolean
  maxRetries?: number
  baseDelayMs?: number
  maxDelayMs?: number
  autoConnect?: boolean
  handlers?: Partial<Record<SseEventName, SseEventHandler>>
}

const DEFAULT_URL = '/api/events/stream'
const DEFAULT_MAX_RETRIES = 5
const DEFAULT_BASE_DELAY_MS = 1000
const DEFAULT_MAX_DELAY_MS = 30_000

function parseEventData(raw: string): unknown {
  if (!raw) return null
  try {
    return JSON.parse(raw)
  } catch {
    return raw
  }
}

export function useSseEvents(options: UseSseEventsOptions = {}) {
  const url = options.url ?? DEFAULT_URL
  const withCredentials = options.withCredentials ?? true
  const maxRetries = options.maxRetries ?? DEFAULT_MAX_RETRIES
  const baseDelayMs = options.baseDelayMs ?? DEFAULT_BASE_DELAY_MS
  const maxDelayMs = options.maxDelayMs ?? DEFAULT_MAX_DELAY_MS
  const autoConnect = options.autoConnect ?? true

  const connected = ref(false)
  const reconnecting = ref(false)
  const stopped = ref(false)
  const retryCount = ref(0)

  const listeners = new Map<string, Set<SseEventHandler>>()
  const boundDomListeners = new Map<string, EventListener>()

  let source: EventSource | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let manuallyClosed = false

  function clearReconnectTimer(): void {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function closeSource(): void {
    if (!source) return
    for (const [eventName, domListener] of boundDomListeners.entries()) {
      source.removeEventListener(eventName, domListener)
    }
    boundDomListeners.clear()
    source.onopen = null
    source.onerror = null
    source.close()
    source = null
  }

  function getOrCreateDomListener(eventName: string): EventListener {
    const existing = boundDomListeners.get(eventName)
    if (existing) return existing

    const domListener: EventListener = (rawEvent) => {
      const messageEvent = rawEvent as MessageEvent
      const payload = parseEventData(String(messageEvent.data ?? ''))
      const callbacks = listeners.get(eventName)
      if (!callbacks) return
      for (const callback of callbacks) {
        callback(payload, messageEvent)
      }
    }
    boundDomListeners.set(eventName, domListener)
    return domListener
  }

  function attachEventListener(eventName: string): void {
    if (!source) return
    source.addEventListener(eventName, getOrCreateDomListener(eventName))
  }

  function on(eventName: SseEventName, handler: SseEventHandler): () => void {
    let set = listeners.get(eventName)
    if (!set) {
      set = new Set()
      listeners.set(eventName, set)
      attachEventListener(eventName)
    }
    set.add(handler)
    return () => off(eventName, handler)
  }

  function off(eventName: SseEventName, handler: SseEventHandler): void {
    const set = listeners.get(eventName)
    if (!set) return
    set.delete(handler)
    if (set.size === 0) {
      listeners.delete(eventName)
      const domListener = boundDomListeners.get(eventName)
      if (domListener && source) {
        source.removeEventListener(eventName, domListener)
      }
      boundDomListeners.delete(eventName)
    }
  }

  function scheduleReconnect(): void {
    if (manuallyClosed) return
    if (retryCount.value >= maxRetries) {
      reconnecting.value = false
      stopped.value = true
      return
    }
    retryCount.value += 1
    reconnecting.value = true
    const delayMs = Math.min(baseDelayMs * 2 ** (retryCount.value - 1), maxDelayMs)
    clearReconnectTimer()
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      openConnection()
    }, delayMs)
  }

  function openConnection(): void {
    if (typeof EventSource === 'undefined') {
      stopped.value = true
      return
    }
    closeSource()
    const nextSource = new EventSource(url, { withCredentials })
    source = nextSource

    nextSource.onopen = () => {
      if (source !== nextSource) return
      connected.value = true
      reconnecting.value = false
      stopped.value = false
      retryCount.value = 0
    }

    nextSource.onerror = () => {
      if (source !== nextSource) return
      connected.value = false
      closeSource()
      scheduleReconnect()
    }

    for (const eventName of listeners.keys()) {
      attachEventListener(eventName)
    }
  }

  function connect(): void {
    manuallyClosed = false
    stopped.value = false
    reconnecting.value = false
    retryCount.value = 0
    clearReconnectTimer()
    openConnection()
  }

  function close(): void {
    manuallyClosed = true
    connected.value = false
    reconnecting.value = false
    clearReconnectTimer()
    closeSource()
  }

  if (options.handlers) {
    for (const [eventName, handler] of Object.entries(options.handlers)) {
      if (handler) {
        on(eventName, handler)
      }
    }
  }

  if (autoConnect) {
    connect()
  }

  if (getCurrentScope()) {
    onScopeDispose(close)
  }

  return {
    connected: readonly(connected),
    reconnecting: readonly(reconnecting),
    stopped: readonly(stopped),
    retryCount: readonly(retryCount),
    on,
    off,
    connect,
    close,
  }
}
