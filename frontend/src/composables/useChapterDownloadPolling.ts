import { onUnmounted, ref } from 'vue'
import { getChapterDownloadStatus } from '@/api/library'
import type { DownloadStatusResponse } from '@/types/models'

export interface StartPollingOptions {
  intervalMs: number
  immediate?: boolean
  onUpdate?: (status: DownloadStatusResponse) => void
  onSettled?: (status: DownloadStatusResponse) => void
}

/**
 * 챕터 다운로드/복호화 진행 상태를 주기적으로 폴링하는 Composable.
 * READY/FAILED 도달 또는 stop() 호출 시 타이머를 자동 정리합니다.
 */
export function useChapterDownloadPolling() {
  const status = ref<DownloadStatusResponse | null>(null)
  const polling = ref(false)

  let timer: ReturnType<typeof setInterval> | null = null
  let activeSession = 0

  function stop(): void {
    activeSession += 1
    if (timer) {
      clearInterval(timer)
      timer = null
    }
    polling.value = false
  }

  function reset(): void {
    stop()
    status.value = null
  }

  function adoptStatus(nextStatus: DownloadStatusResponse): void {
    stop()
    status.value = nextStatus
  }

  async function pollOnce(chapterId: number, session: number, options: StartPollingOptions): Promise<void> {
    try {
      const res = await getChapterDownloadStatus(chapterId)
      if (session !== activeSession) return
      if (res.status === 'IDLE' && status.value?.status === 'DOWNLOADING') {
        return
      }
      status.value = res
      options.onUpdate?.(res)

      if (res.status === 'READY' || res.status === 'FAILED') {
        stop()
        options.onSettled?.(res)
      }
    } catch {
      // 일시적 폴링 오류는 다음 주기에 재시도하거나 외부 로딩 종료 시 정리됨
    }
  }

  function start(chapterId: number, options: StartPollingOptions): void {
    stop()
    const session = ++activeSession
    polling.value = true

    if (options.immediate) {
      void pollOnce(chapterId, session, options)
    }
    timer = setInterval(() => {
      void pollOnce(chapterId, session, options)
    }, options.intervalMs)
  }

  onUnmounted(() => {
    stop()
  })

  return {
    status,
    polling,
    start,
    stop,
    reset,
    adoptStatus,
  }
}
