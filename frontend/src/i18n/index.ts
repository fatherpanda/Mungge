import { readonly, watch } from 'vue'
import { createI18n } from 'vue-i18n'
import en from './en.json'
import ko from './ko.json'

const STORAGE_KEY = 'manhwa-cloud-locale'
const DEFAULT_LOCALE = 'ko'
const messages = { ko, en }

type Locale = keyof typeof messages

function isSupportedLocale(value: unknown): value is Locale {
  return value === 'ko' || value === 'en'
}

function initialLocale(): Locale {
  try {
    const saved = globalThis.localStorage?.getItem(STORAGE_KEY)
    if (isSupportedLocale(saved)) return saved
  } catch {
    // The app can still switch languages when browser storage is unavailable.
  }
  return DEFAULT_LOCALE
}

export const i18n = createI18n({
  legacy: false,
  globalInjection: false,
  locale: initialLocale(),
  fallbackLocale: DEFAULT_LOCALE,
  messages,
})

export const locale = readonly(i18n.global.locale)
export const { t } = i18n.global

export function setLocale(value: unknown): void {
  if (!isSupportedLocale(value)) return
  i18n.global.locale.value = value
  try {
    globalThis.localStorage?.setItem(STORAGE_KEY, value)
  } catch {
    // Keep the selected language for the current session.
  }
}

watch(locale, (value) => {
  if (typeof document !== 'undefined') document.documentElement.lang = value
}, { immediate: true, flush: 'sync' })
