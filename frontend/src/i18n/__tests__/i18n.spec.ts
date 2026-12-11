import { afterEach, describe, expect, it, vi } from 'vitest'
import { computed } from 'vue'
import { AGE_RATING_OPTIONS } from '@/utils/formatters'
import { locale, setLocale, t } from '..'
import en from '../en.json'
import ko from '../ko.json'

function flatten(messages: Record<string, unknown>, prefix = ''): Record<string, string> {
  return Object.fromEntries(Object.entries(messages).flatMap(([key, value]) => {
    const path = prefix + key
    return typeof value === 'string'
      ? [[path, value]]
      : Object.entries(flatten(value as Record<string, unknown>, path + '.'))
  }))
}

function parameters(message: string): string[] {
  return [...new Set(Array.from(message.matchAll(/\{([\w]+)\}/g), (match) => match[1]))].sort()
}

describe('app translations', () => {
  afterEach(() => {
    setLocale('ko')
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('keeps both message catalogs and their interpolation parameters in sync', () => {
    const korean = flatten(ko)
    const english = flatten(en)
    expect(Object.keys(english).sort()).toEqual(Object.keys(korean).sort())
    const error = vi.spyOn(console, 'error')

    for (const language of ['ko', 'en'] as const) {
      setLocale(language)
      for (const key of Object.keys(korean)) {
        const names = parameters(korean[key])
        expect(parameters(english[key]), key).toEqual(names)
        const values = Object.fromEntries(names.map((name) => [name, 'sample']))
        const translated = t(key, values)
        expect(translated, key).toBeTruthy()
        expect(translated, key).not.toBe(key)
      }
    }
    expect(error).not.toHaveBeenCalled()
  })

  it('updates translated labels immediately and saves supported selections', () => {
    const storage = { setItem: vi.fn() }
    vi.stubGlobal('localStorage', storage)
    const label = computed(() => AGE_RATING_OPTIONS[0].label)
    expect(label.value).toBe('전체이용가')

    setLocale('en')
    expect(label.value).toBe('Everyone')
    expect(t('series.pageCount', { totalPages: 1 }, 1)).toBe('1 page')
    expect(t('series.pageCount', { totalPages: 2 }, 2)).toBe('2 pages')
    expect(storage.setItem).toHaveBeenCalledWith('manhwa-cloud-locale', 'en')

    setLocale('unsupported')
    expect(locale.value).toBe('en')
    expect(storage.setItem).toHaveBeenCalledTimes(1)
  })
})
