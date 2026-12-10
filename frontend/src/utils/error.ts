import axios, { isAxiosError } from 'axios'

/**
 * 요청이 AbortController 또는 Axios 취소에 의해 중단되었는지 판별합니다.
 */
export function isRequestCanceled(err: unknown): boolean {
  if (axios.isCancel(err)) return true
  if (isAxiosError(err) && err.code === 'ERR_CANCELED') return true
  if (err && typeof err === 'object' && 'name' in err) {
    const name = (err as { name?: unknown }).name
    if (name === 'CanceledError' || name === 'AbortError') return true
  }
  return false
}

/**
 * API 에러 객체에서 사용자에게 표시할 메시지를 추출합니다.
 * 응답 본문에 유효한 메시지가 없으면 fallback 문자열을 반환합니다.
 */
export function extractApiErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err)) {
    const data = err.response?.data
    if (typeof data === 'string' && data.trim()) {
      return data.trim()
    }
    if (data && typeof data === 'object') {
      const record = data as Record<string, unknown>
      for (const key of ['message', 'detail', 'error'] as const) {
        const value = record[key]
        if (typeof value === 'string' && value.trim()) {
          return value.trim()
        }
      }
    }
  }
  return fallback
}
