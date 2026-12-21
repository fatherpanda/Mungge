import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useSseEvents } from '@/composables/useSseEvents'

class MockEventSource {
  static instances: MockEventSource[] = []

  url: string
  withCredentials: boolean
  onopen: ((ev: Event) => void) | null = null
  onerror: ((ev: Event) => void) | null = null
  closed = false
  private listeners = new Map<string, Set<EventListener>>()

  constructor(url: string, init?: EventSourceInit) {
    this.url = url
    this.withCredentials = Boolean(init?.withCredentials)
    MockEventSource.instances.push(this)
  }

  addEventListener(type: string, listener: EventListener): void {
    let set = this.listeners.get(type)
    if (!set) {
      set = new Set()
      this.listeners.set(type, set)
    }
    set.add(listener)
  }

  removeEventListener(type: string, listener: EventListener): void {
    this.listeners.get(type)?.delete(listener)
  }

  close(): void {
    this.closed = true
  }

  emitOpen(): void {
    this.onopen?.(new Event('open'))
  }

  emitError(): void {
    this.onerror?.(new Event('error'))
  }

  emitEvent(type: string, data: string): void {
    const event = new MessageEvent(type, { data })
    for (const listener of this.listeners.get(type) ?? []) {
      listener(event)
    }
  }
}

describe('useSseEvents', () => {
  beforeEach(() => {
    MockEventSource.instances = []
    vi.useFakeTimers()
    vi.stubGlobal('EventSource', MockEventSource)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('connects with credentials and dispatches parsed and raw event payloads', () => {
    const onScan = vi.fn()
    const onPing = vi.fn()

    const scope = effectScope()
    const sse = scope.run(() =>
      useSseEvents({
        handlers: {
          'ingest.scan.completed': onScan,
          ping: onPing,
        },
      }),
    )!

    expect(MockEventSource.instances).toHaveLength(1)
    const source = MockEventSource.instances[0]
    expect(source.url).toBe('/api/events/stream')
    expect(source.withCredentials).toBe(true)

    source.emitOpen()
    expect(sse.connected.value).toBe(true)

    source.emitEvent('ingest.scan.completed', '{"libraryId":3}')
    expect(onScan).toHaveBeenCalledTimes(1)
    expect(onScan.mock.calls[0][0]).toEqual({ libraryId: 3 })

    source.emitEvent('ping', 'keepalive')
    expect(onPing).toHaveBeenCalledTimes(1)
    expect(onPing.mock.calls[0][0]).toBe('keepalive')

    scope.stop()
    expect(source.closed).toBe(true)
    expect(sse.connected.value).toBe(false)
  })

  it('reconnects with exponential backoff capped at 30s and stops after 5 retries', () => {
    const scope = effectScope()
    const sse = scope.run(() => useSseEvents())!

    expect(MockEventSource.instances).toHaveLength(1)

    const expectedDelays = [1000, 2000, 4000, 8000, 16000]
    for (let i = 0; i < expectedDelays.length; i++) {
      const current = MockEventSource.instances[MockEventSource.instances.length - 1]
      current.emitError()
      expect(current.closed).toBe(true)
      expect(sse.connected.value).toBe(false)
      expect(sse.reconnecting.value).toBe(true)
      expect(sse.stopped.value).toBe(false)
      expect(sse.retryCount.value).toBe(i + 1)

      vi.advanceTimersByTime(expectedDelays[i] - 1)
      expect(MockEventSource.instances).toHaveLength(i + 1)
      vi.advanceTimersByTime(1)
      expect(MockEventSource.instances).toHaveLength(i + 2)
    }

    // 6th error exceeds maxRetries (5) and stops safely
    const finalSource = MockEventSource.instances[MockEventSource.instances.length - 1]
    finalSource.emitError()
    expect(sse.reconnecting.value).toBe(false)
    expect(sse.stopped.value).toBe(true)

    vi.advanceTimersByTime(60_000)
    expect(MockEventSource.instances).toHaveLength(6)

    scope.stop()
  })

  it('resets retry count after a successful reopen and cancels pending timer on close', () => {
    const scope = effectScope()
    const sse = scope.run(() => useSseEvents({ baseDelayMs: 500, maxDelayMs: 1000 }))!

    MockEventSource.instances[0].emitError()
    expect(sse.retryCount.value).toBe(1)
    vi.advanceTimersByTime(500)
    expect(MockEventSource.instances).toHaveLength(2)

    MockEventSource.instances[1].emitOpen()
    expect(sse.connected.value).toBe(true)
    expect(sse.retryCount.value).toBe(0)

    MockEventSource.instances[1].emitError()
    expect(sse.retryCount.value).toBe(1)

    scope.stop()
    vi.advanceTimersByTime(10_000)
    expect(MockEventSource.instances).toHaveLength(2)
  })
})
