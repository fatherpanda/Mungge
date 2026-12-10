import { describe, expect, it } from 'vitest'
import {
  AGE_RATING_OPTIONS,
  PUBLICATION_STATUS_OPTIONS,
  formatAgeRating,
  formatBytes,
  formatPublicationStatus,
} from '@/utils/formatters'

describe('formatAgeRating', () => {
  it('maps known age ratings to Korean labels', () => {
    expect(formatAgeRating('EVERYONE')).toBe('전체이용가')
    expect(formatAgeRating('TEEN')).toBe('15세 이상')
    expect(formatAgeRating('MATURE')).toBe('17세 이상')
    expect(formatAgeRating('ADULT')).toBe('성인')
    expect(formatAgeRating('UNKNOWN')).toBe('미지정')
  })

  it('normalizes casing and whitespace and handles empty values', () => {
    expect(formatAgeRating(' teen ')).toBe('15세 이상')
    expect(formatAgeRating(null)).toBe('미지정')
    expect(formatAgeRating(undefined)).toBe('미지정')
    expect(formatAgeRating('')).toBe('미지정')
  })

  it('returns the original value for unmapped codes', () => {
    expect(formatAgeRating('CUSTOM_RATING')).toBe('CUSTOM_RATING')
  })

  it('keeps AGE_RATING_OPTIONS labels consistent with formatAgeRating', () => {
    for (const opt of AGE_RATING_OPTIONS) {
      expect(opt.label).toBe(formatAgeRating(opt.value))
    }
  })
})

describe('formatPublicationStatus', () => {
  it('maps known publication statuses to Korean labels', () => {
    expect(formatPublicationStatus('ONGOING')).toBe('연재중')
    expect(formatPublicationStatus('COMPLETED')).toBe('완결')
    expect(formatPublicationStatus('HIATUS')).toBe('휴재')
    expect(formatPublicationStatus('CANCELLED')).toBe('연재중단')
    expect(formatPublicationStatus('UNKNOWN')).toBe('미지정')
  })

  it('normalizes casing and whitespace and handles empty values', () => {
    expect(formatPublicationStatus(' ongoing ')).toBe('연재중')
    expect(formatPublicationStatus(null)).toBe('미지정')
    expect(formatPublicationStatus(undefined)).toBe('미지정')
    expect(formatPublicationStatus('   ')).toBe('미지정')
  })

  it('returns the original value for unmapped codes', () => {
    expect(formatPublicationStatus('SPECIAL')).toBe('SPECIAL')
  })

  it('keeps PUBLICATION_STATUS_OPTIONS labels consistent with formatPublicationStatus', () => {
    for (const opt of PUBLICATION_STATUS_OPTIONS) {
      expect(opt.label).toBe(formatPublicationStatus(opt.value))
    }
  })
})

describe('formatBytes', () => {
  it('formats zero, negative, and non-finite inputs as 0 B', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(-1024)).toBe('0 B')
    expect(formatBytes(Number.NaN)).toBe('0 B')
    expect(formatBytes(Number.POSITIVE_INFINITY)).toBe('0 B')
  })

  it('formats byte, KB, MB, GB, and TB values accurately', () => {
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(1024)).toBe('1.0 KB')
    expect(formatBytes(1536)).toBe('1.5 KB')
    expect(formatBytes(1024 * 1024)).toBe('1.0 MB')
    expect(formatBytes(2.5 * 1024 * 1024, 2)).toBe('2.50 MB')
    expect(formatBytes(3 * 1024 * 1024 * 1024)).toBe('3.0 GB')
    expect(formatBytes(2 * 1024 ** 4)).toBe('2.0 TB')
  })
})
