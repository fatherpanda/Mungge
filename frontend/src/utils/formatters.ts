import type { AgeRating, PublicationStatus } from '@/types/models'

const AGE_RATING_LABELS: Record<string, string> = {
  EVERYONE: '전체이용가',
  TEEN: '15세 이상',
  MATURE: '17세 이상',
  ADULT: '성인',
  UNKNOWN: '미지정',
}

const PUBLICATION_STATUS_LABELS: Record<string, string> = {
  ONGOING: '연재중',
  COMPLETED: '완결',
  HIATUS: '휴재',
  CANCELLED: '연재중단',
  UNKNOWN: '미지정',
}

export const AGE_RATING_OPTIONS: ReadonlyArray<{ value: AgeRating; label: string }> = [
  { value: 'EVERYONE', label: AGE_RATING_LABELS.EVERYONE },
  { value: 'TEEN', label: AGE_RATING_LABELS.TEEN },
  { value: 'MATURE', label: AGE_RATING_LABELS.MATURE },
  { value: 'ADULT', label: AGE_RATING_LABELS.ADULT },
]

export const PUBLICATION_STATUS_OPTIONS: ReadonlyArray<{ value: PublicationStatus; label: string }> = [
  { value: 'ONGOING', label: PUBLICATION_STATUS_LABELS.ONGOING },
  { value: 'COMPLETED', label: PUBLICATION_STATUS_LABELS.COMPLETED },
  { value: 'HIATUS', label: PUBLICATION_STATUS_LABELS.HIATUS },
]

/**
 * 연령 등급 코드를 한국어 라벨로 변환합니다.
 */
export function formatAgeRating(rating?: AgeRating | string | null): string {
  if (!rating || !rating.trim()) return AGE_RATING_LABELS.UNKNOWN
  const normalized = rating.trim().toUpperCase()
  return AGE_RATING_LABELS[normalized] ?? rating
}

/**
 * 연재 상태 코드를 한국어 라벨로 변환합니다.
 */
export function formatPublicationStatus(status?: PublicationStatus | string | null): string {
  if (!status || !status.trim()) return PUBLICATION_STATUS_LABELS.UNKNOWN
  const normalized = status.trim().toUpperCase()
  return PUBLICATION_STATUS_LABELS[normalized] ?? status
}

/**
 * 바이트 크기를 사람이 읽기 쉬운 단위(B, KB, MB, GB, TB) 문자열로 변환합니다.
 */
export function formatBytes(bytes: number, decimals = 1): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  const k = 1024
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(k)), units.length - 1)
  const value = bytes / Math.pow(k, index)
  if (index === 0) return `${Math.round(value)} B`
  const precision = Math.max(0, Math.floor(decimals))
  return `${value.toFixed(precision)} ${units[index]}`
}
