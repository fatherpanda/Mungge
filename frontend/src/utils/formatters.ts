import { locale, t } from '@/i18n'
import type { AgeRating, PublicationStatus, StorageType, UserRole } from '@/types/models'

const AGE_RATING_LABELS: Record<string, string> = {
  EVERYONE: 'metadata.everyone',
  TEEN: 'metadata.teen',
  MATURE: 'metadata.mature',
  ADULT: 'metadata.adult',
}

const PUBLICATION_STATUS_LABELS: Record<string, string> = {
  ONGOING: 'metadata.ongoing',
  COMPLETED: 'metadata.completed',
  HIATUS: 'metadata.hiatus',
  CANCELLED: 'metadata.cancelled',
}

export const AGE_RATING_OPTIONS = (['EVERYONE', 'TEEN', 'MATURE', 'ADULT'] as const).map((value) => ({
  value,
  get label() { return formatAgeRating(value) },
}))

export const PUBLICATION_STATUS_OPTIONS = (['ONGOING', 'COMPLETED', 'HIATUS'] as const).map((value) => ({
  value,
  get label() { return formatPublicationStatus(value) },
}))

/**
 * 연령 등급 코드를 현재 언어의 라벨로 변환합니다.
 */
export function formatAgeRating(rating?: AgeRating | string | null): string {
  if (!rating?.trim()) return t('metadata.unspecified')
  const normalized = rating.trim().toUpperCase()
  if (normalized === 'UNKNOWN') return t('metadata.unspecified')
  return Object.hasOwn(AGE_RATING_LABELS, normalized) ? t(AGE_RATING_LABELS[normalized]) : rating
}

/**
 * 연재 상태 코드를 현재 언어의 라벨로 변환합니다.
 */
export function formatPublicationStatus(status?: PublicationStatus | string | null): string {
  if (!status?.trim()) return t('metadata.unspecified')
  const normalized = status.trim().toUpperCase()
  if (normalized === 'UNKNOWN') return t('metadata.unspecified')
  return Object.hasOwn(PUBLICATION_STATUS_LABELS, normalized) ? t(PUBLICATION_STATUS_LABELS[normalized]) : status
}

const accessRatingKeys: Record<AgeRating, string> = {
  EVERYONE: 'metadata.everyone',
  TEEN: 'metadata.accessTeen',
  MATURE: 'metadata.accessMature',
  ADULT: 'metadata.accessAdult',
}

export function formatAccessRating(rating: AgeRating): string {
  return t(accessRatingKeys[rating])
}

export function formatUserRole(role: UserRole): string {
  return t(role === 'ADMIN' ? 'users.adminRole' : 'users.userRole')
}

export function formatStorageType(storageType: StorageType): string {
  return t(storageType === 'GDRIVE_ENC' ? 'metadata.encryptedDriveStorage' : 'metadata.localStorage')
}

export function formatDateTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat(locale.value, { dateStyle: 'medium', timeStyle: 'short' }).format(date)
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
