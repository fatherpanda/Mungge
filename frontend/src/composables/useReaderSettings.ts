import { t } from '@/i18n'
import { computed, ref, type Ref } from 'vue'
import * as readerApi from '@/api/reader'
import type {
  ReaderScopeType,
  ReaderSettingKey,
  ReaderSettingSources,
  ResolvedReaderSettings,
} from '@/types/models'

export const DEFAULT_READER_SETTINGS: ResolvedReaderSettings = {
  readDirection: 'RTL',
  pageSize: 2,
  firstPageSingle: true,
  pageEffect: 'slide',
  webtoonSideMargin: 0,
  backgroundTheme: '#111215',
}

export const DEFAULT_READER_SOURCES: ReaderSettingSources = {
  readDirection: 'LIBRARY',
  pageSize: 'LIBRARY',
  firstPageSingle: 'LIBRARY',
  pageEffect: 'LIBRARY',
  webtoonSideMargin: 'LIBRARY',
  backgroundTheme: 'LIBRARY',
}

export interface UseReaderSettingsOptions {
  seriesId: Ref<number | null>
  chapterId: Ref<number | null>
  initialSettings?: Partial<ResolvedReaderSettings>
  initialSources?: Partial<ReaderSettingSources>
  onSaved?: (key: ReaderSettingKey, scope: ReaderScopeType) => void
  onError?: (message: string) => void
}

/**
 * 다단계 상속(LIBRARY -> SERIES -> CHAPTER) 만화 뷰어 설정 관리 Composable.
 * - `firstPageSingle`은 기본 저장 대상을 `CHAPTER`(이 권에만 저장)로 지정합니다.
 * - 나머지 설정(`readDirection`, `pageSize`, `pageEffect`, `webtoonSideMargin`, `backgroundTheme`)은
 *   기본 저장 대상을 `SERIES`(시리즈 저장)로 지정합니다.
 */
export function useReaderSettings(options: UseReaderSettingsOptions) {
  const settings = ref<ResolvedReaderSettings>({
    ...DEFAULT_READER_SETTINGS,
    ...options.initialSettings,
  })
  const sources = ref<ReaderSettingSources>({
    ...DEFAULT_READER_SOURCES,
    ...options.initialSources,
  })
  const loading = ref(false)
  const saving = ref(false)
  const lastError = ref<string | null>(null)
  let loadRequestSeq = 0

  const isWebtoonMode = computed(() => settings.value.readDirection === 'TB')

  const settingSummaryBadge = computed(() => {
    const s = settings.value
    if (s.readDirection === 'TB') {
      return t('readerSettings.webtoonSummary', { webtoonSideMargin: s.webtoonSideMargin })
    }
    const singleLabel = s.pageSize === 2 ? (s.firstPageSingle ? t('readerSettings.firstPageSummary') : ' · 1-2p') : ''
    return `(${s.readDirection} · ${s.pageSize}P${singleLabel})`
  })

  function getDefaultSaveScope(key: ReaderSettingKey): ReaderScopeType {
    return key === 'firstPageSingle' ? 'CHAPTER' : 'SERIES'
  }

  function resolveScopeId(scopeType: ReaderScopeType): number | null {
    if (scopeType === 'CHAPTER') return options.chapterId.value
    if (scopeType === 'SERIES') return options.seriesId.value
    return null
  }

  async function loadResolvedSettings(chapterId: number): Promise<void> {
    const seq = ++loadRequestSeq
    loading.value = true
    lastError.value = null
    try {
      const data = await readerApi.resolveReaderSettings(chapterId)
      if (seq !== loadRequestSeq) return
      if ('settings' in data && 'sources' in data) {
        settings.value = { ...DEFAULT_READER_SETTINGS, ...data.settings }
        sources.value = { ...DEFAULT_READER_SOURCES, ...data.sources }
      } else {
        settings.value = { ...DEFAULT_READER_SETTINGS, ...data }
      }
    } catch {
      if (seq !== loadRequestSeq) return
      lastError.value = t('readerSettings.loadFailed')
      options.onError?.(lastError.value)
    } finally {
      if (seq === loadRequestSeq) {
        loading.value = false
      }
    }
  }

  async function updateField<K extends ReaderSettingKey>(
    key: K,
    value: ResolvedReaderSettings[K],
    scopeOverride?: ReaderScopeType,
  ): Promise<void> {
    const targetScope = scopeOverride ?? getDefaultSaveScope(key)
    const scopeId = resolveScopeId(targetScope)

    const prevValue = settings.value[key]
    const prevSource = sources.value[key]

    // 낙관적 즉시 반영
    settings.value = { ...settings.value, [key]: value }
    sources.value = { ...sources.value, [key]: targetScope }

    if (scopeId === null) {
      return
    }

    saving.value = true
    lastError.value = null
    try {
      await readerApi.saveReaderSettings({
        scopeType: targetScope,
        scopeId,
        [key]: value,
      })
      options.onSaved?.(key, targetScope)
    } catch {
      // 저장 실패 시 롤백
      settings.value = { ...settings.value, [key]: prevValue }
      sources.value = { ...sources.value, [key]: prevSource }
      lastError.value = t('readerSettings.saveFailed')
      options.onError?.(lastError.value)
    } finally {
      saving.value = false
    }
  }

  async function resetField(key: ReaderSettingKey): Promise<void> {
    const currentScope = sources.value[key]
    if (currentScope === 'LIBRARY') {
      return
    }
    const scopeId = resolveScopeId(currentScope)
    if (scopeId === null) {
      sources.value = { ...sources.value, [key]: 'LIBRARY' }
      return
    }

    saving.value = true
    lastError.value = null
    try {
      await readerApi.saveReaderSettings({
        scopeType: currentScope,
        scopeId,
        [key]: null,
      })
      if (options.chapterId.value !== null) {
        await loadResolvedSettings(options.chapterId.value)
      }
    } catch {
      lastError.value = t('readerSettings.restoreFailed')
      options.onError?.(lastError.value)
    } finally {
      saving.value = false
    }
  }

  return {
    settings,
    sources,
    loading,
    saving,
    lastError,
    isWebtoonMode,
    settingSummaryBadge,
    getDefaultSaveScope,
    loadResolvedSettings,
    updateField,
    resetField,
  }
}
