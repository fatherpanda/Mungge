import { t } from '@/i18n'
import { computed, ref, type Ref } from 'vue'
import * as readerApi from '@/api/reader'
import type {
  ReaderDeviceKey,
  ReaderScopeType,
  ReaderSettingKey,
  ReaderSettingSources,
  ReaderSettingsUpsertPayload,
  ResolvedReaderSettings,
} from '@/types/models'

export const DEFAULT_READER_SETTINGS: ResolvedReaderSettings = {
  readDirection: 'RTL',
  pageSize: 2,
  firstPageSingle: true,
  pageEffect: 'slide',
  webtoonSideMargin: 0,
  fitMode: 'screen',
  backgroundTheme: '#111215',
  brightness: 100,
  contrast: 100,
  gutter: 0,
  autoHideMs: 3500,
}

export const DEFAULT_READER_SOURCES: ReaderSettingSources = {
  readDirection: 'LIBRARY',
  pageSize: 'LIBRARY',
  firstPageSingle: 'LIBRARY',
  pageEffect: 'LIBRARY',
  webtoonSideMargin: 'LIBRARY',
  fitMode: 'LIBRARY',
  backgroundTheme: 'LIBRARY',
  brightness: 'LIBRARY',
  contrast: 'LIBRARY',
  gutter: 'LIBRARY',
  autoHideMs: 'LIBRARY',
}

export interface UseReaderSettingsOptions {
  seriesId: Ref<number | null>
  chapterId: Ref<number | null>
  initialSettings?: Partial<ResolvedReaderSettings>
  initialSources?: Partial<ReaderSettingSources>
  isAdmin?: Ref<boolean>
  onSaved?: (key: ReaderSettingKey, scope: ReaderScopeType, isPublic: boolean) => void
  onError?: (message: string) => void
}

export const READER_DEVICE_STORAGE_KEY = 'manhwa-cloud-reader-device'

export function readSavedReaderDevice(): ReaderDeviceKey {
  try {
    const saved = localStorage.getItem(READER_DEVICE_STORAGE_KEY)
    if (saved === 'PHONE' || saved === 'TABLET' || saved === 'PC') return saved
  } catch {
    // A browser may disable local storage.
  }
  return 'DEFAULT'
}

export function writeSavedReaderDevice(key: ReaderDeviceKey): void {
  try {
    localStorage.setItem(READER_DEVICE_STORAGE_KEY, key)
  } catch {
    // The selection still applies for this reader session.
  }
}

/**
 * 다단계 상속(LIBRARY -> SERIES -> CHAPTER) 만화 뷰어 설정 관리 Composable.
 * - `firstPageSingle`은 기본 저장 대상을 `CHAPTER`(이 권에만 저장)로 지정합니다.
 * - `fitMode`는 이 권에 이미 설정된 경우 동일한 범위에 저장합니다.
 * - 그 밖의 기본 저장 대상은 `SERIES`(시리즈 저장)입니다.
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
  const saveAsPublic = ref(false)
  const lastError = ref<string | null>(null)
  let loadRequestSeq = 0
  const deviceKey = ref<ReaderDeviceKey>(readSavedReaderDevice())

  const editing = ref(false)
  const pendingResets = ref<ReaderSettingKey[]>([])
  const changes = new Map<string, ReaderSettingsUpsertPayload>()
  const clearedProfiles = new Set<ReaderDeviceKey>()
  let snapshot: { settings: ResolvedReaderSettings; sources: ReaderSettingSources; device: ReaderDeviceKey; shared: boolean }

  function beginPreview(): void {
    snapshot = { settings: settings.value, sources: sources.value, device: deviceKey.value, shared: saveAsPublic.value }
    editing.value = true
    saveAsPublic.value = false
    changes.clear()
    clearedProfiles.clear()
    pendingResets.value = []
  }

  function cancelPreview(): void {
    if (!editing.value || saving.value) return
    ++loadRequestSeq
    loading.value = false
    settings.value = snapshot.settings
    sources.value = snapshot.sources
    deviceKey.value = snapshot.device
    saveAsPublic.value = snapshot.shared
    editing.value = false
  }

  function draftKey(key: ReaderSettingKey): string {
    return (settingDevice(key) ?? 'DEFAULT') + ':' + key
  }

  function previewChanges(): void {
    const resets: ReaderSettingKey[] = []
    const preview = { ...settings.value }
    for (const key of Object.keys(DEFAULT_READER_SETTINGS) as ReaderSettingKey[]) {
      const change = changes.get(draftKey(key))
      if (!change) continue
      if (change[key] === null) resets.push(key)
      else Object.assign(preview, { [key]: change[key] })
    }
    pendingResets.value = resets
    settings.value = preview
  }

  async function savePreview(): Promise<boolean> {
    if (!editing.value || saving.value || loading.value) return false
    saving.value = true
    try {
      const payload: ReaderSettingsUpsertPayload[] = []
      for (const profile of clearedProfiles) {
        for (const scopeType of ['SERIES', 'CHAPTER'] as const) {
          const scopeId = resolveScopeId(scopeType)
          if (scopeId != null) payload.push({ scopeType, scopeId, deviceKey: profile, pageSize: null, fitMode: null })
        }
      }
      for (const change of changes.values()) {
        const shared = saveAsPublic.value && deviceKey.value === 'DEFAULT' && !change.deviceKey
        payload.push(shared ? { ...change, isPublic: true } : change)
      }
      if (payload.length) await readerApi.saveReaderDraft(payload)
      writeSavedReaderDevice(deviceKey.value)
      editing.value = false
      if (options.chapterId.value !== null) await loadResolvedSettings(options.chapterId.value)
      return true
    } catch {
      options.onError?.(t('readerSettings.saveFailed'))
      return false
    } finally {
      saving.value = false
    }
  }

  function setSaveAsPublic(value: boolean): void {
    saveAsPublic.value = Boolean(options.isAdmin?.value) && value
  }

  async function selectDevice(key: ReaderDeviceKey): Promise<void> {
    const previous = deviceKey.value
    deviceKey.value = key
    if (!editing.value) writeSavedReaderDevice(key)
    if (options.chapterId.value !== null) await loadResolvedSettings(options.chapterId.value)
    if (editing.value && lastError.value) deviceKey.value = previous
  }

  function settingDevice(key: ReaderSettingKey): ReaderDeviceKey | undefined {
    return deviceKey.value !== 'DEFAULT' && (key === 'pageSize' || key === 'fitMode') ? deviceKey.value : undefined
  }

  async function clearDeviceOverrides(): Promise<void> {
    if (deviceKey.value === 'DEFAULT' || saving.value) return
    const key = deviceKey.value
    if (editing.value) {
      clearedProfiles.add(key)
      changes.delete(draftKey('pageSize'))
      changes.delete(draftKey('fitMode'))
      await selectDevice(key)
      return
    }
    saving.value = true
    try {
      if (options.seriesId.value !== null) {
        await readerApi.deleteReaderSettings({ scopeType: 'SERIES', scopeId: options.seriesId.value, deviceKey: key })
      }
      if (options.chapterId.value !== null) {
        await readerApi.deleteReaderSettings({ scopeType: 'CHAPTER', scopeId: options.chapterId.value, deviceKey: key })
        await loadResolvedSettings(options.chapterId.value)
      }
    } catch {
      options.onError?.(t('readerSettings.restoreFailed'))
    } finally {
      saving.value = false
    }
  }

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
    if (key === 'firstPageSingle' || (key === 'fitMode' && sources.value.fitMode === 'CHAPTER')) {
      return 'CHAPTER'
    }
    return 'SERIES'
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
      const data = deviceKey.value === 'DEFAULT' || (editing.value && clearedProfiles.has(deviceKey.value))
        ? await readerApi.resolveReaderSettings(chapterId)
        : await readerApi.resolveReaderSettings(chapterId, deviceKey.value)
      if (seq !== loadRequestSeq) return
      if ('settings' in data && 'sources' in data) {
        settings.value = { ...DEFAULT_READER_SETTINGS, ...data.settings }
        sources.value = { ...DEFAULT_READER_SOURCES, ...data.sources }
      } else {
        settings.value = { ...DEFAULT_READER_SETTINGS, ...data }
      }
      if (settings.value.backgroundTheme === 'dark') settings.value.backgroundTheme = '#111215'
      if (settings.value.backgroundTheme === 'sepia') settings.value.backgroundTheme = '#2b2620'
      if (editing.value) previewChanges()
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
    isPublicOverride?: boolean,
  ): Promise<void> {
    const targetScope = scopeOverride ?? getDefaultSaveScope(key)
    const scopeId = resolveScopeId(targetScope)
    const device = settingDevice(key)
    const isPublic = Boolean(options.isAdmin?.value) && !device && (isPublicOverride ?? saveAsPublic.value)

    if (editing.value && scopeId !== null) {
      changes.set(draftKey(key), {
        scopeType: targetScope, scopeId, [key]: value,
        ...(device ? { deviceKey: device } : {}),
      })
      previewChanges()
      return
    }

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
        ...(isPublic ? { isPublic: true } : {}),
        ...(device ? { deviceKey: device } : {}),
      })
      options.onSaved?.(key, targetScope, isPublic)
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

  async function resetField(key: ReaderSettingKey, isPublicOverride?: boolean): Promise<void> {
    const currentScope = sources.value[key]
    if (currentScope === 'LIBRARY') {
      return
    }
    const scopeId = resolveScopeId(currentScope)
    if (scopeId === null) {
      sources.value = { ...sources.value, [key]: 'LIBRARY' }
      return
    }

    const device = settingDevice(key)
    const isPublic = Boolean(options.isAdmin?.value) && !device && (isPublicOverride ?? saveAsPublic.value)

    if (editing.value) {
      changes.set(draftKey(key), {
        scopeType: currentScope, scopeId, [key]: null,
        ...(device ? { deviceKey: device } : {}),
      })
      previewChanges()
      return
    }

    saving.value = true
    lastError.value = null
    try {
      await readerApi.saveReaderSettings({
        scopeType: currentScope,
        scopeId,
        [key]: null,
        ...(isPublic ? { isPublic: true } : {}),
        ...(device ? { deviceKey: device } : {}),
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
    beginPreview,
    savePreview,
    cancelPreview,
    pendingResets,
    loading,
    saving,
    saveAsPublic,
    setSaveAsPublic,
    lastError,
    isWebtoonMode,
    settingSummaryBadge,
    deviceKey,
    selectDevice,
    clearDeviceOverrides,
    getDefaultSaveScope,
    loadResolvedSettings,
    updateField,
    resetField,
  }
}
