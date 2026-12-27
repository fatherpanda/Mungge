import { ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { resolveReaderSettings, saveReaderDraft, saveReaderSettings } from '@/api/reader'
import { useReaderSettings } from '@/composables/useReaderSettings'

vi.mock('@/api/reader', () => ({
  saveReaderSettings: vi.fn(),
  saveReaderDraft: vi.fn(),
  resolveReaderSettings: vi.fn(),
  deleteReaderSettings: vi.fn(),
}))

describe('fit mode save scope', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('updates an existing chapter override so it cannot mask the new value on reload', async () => {
    const reader = useReaderSettings({
      seriesId: ref(10),
      chapterId: ref(20),
      initialSources: { fitMode: 'CHAPTER' },
    })

    await reader.updateField('fitMode', 'width')

    expect(saveReaderSettings).toHaveBeenCalledExactlyOnceWith({
      scopeType: 'CHAPTER', scopeId: 20, fitMode: 'width',
    })
  })

  it('saves fit mode to the series when the chapter inherits it', async () => {
    const reader = useReaderSettings({ seriesId: ref(10), chapterId: ref(20) })

    await reader.updateField('fitMode', 'height')

    expect(saveReaderSettings).toHaveBeenCalledExactlyOnceWith({
      scopeType: 'SERIES', scopeId: 10, fitMode: 'height',
    })
  })
})

describe('shared reader settings (isPublic)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(resolveReaderSettings).mockResolvedValue({
      settings: {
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
      },
      sources: {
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
      },
    })
  })

  it('only persists confirmed previews, using the final sharing choice and chapter scope', async () => {
    const reader = useReaderSettings({ seriesId: ref(10), chapterId: ref(20), isAdmin: ref(true) })
    reader.beginPreview()
    await reader.updateField('brightness', 80)
    await reader.selectDevice('PHONE')
    await reader.clearDeviceOverrides()
    reader.cancelPreview()
    expect(reader.settings.value.brightness).toBe(100)
    expect(reader.deviceKey.value).toBe('DEFAULT')
    expect(saveReaderSettings).not.toHaveBeenCalled()
    expect(saveReaderDraft).not.toHaveBeenCalled()

    reader.beginPreview()
    await reader.updateField('firstPageSingle', false)
    reader.setSaveAsPublic(true)
    await reader.savePreview()
    expect(saveReaderDraft).toHaveBeenCalledExactlyOnceWith([
      { scopeType: 'CHAPTER', scopeId: 20, firstPageSingle: false, isPublic: true },
    ])
  })

  it('sends isPublic: true for admins when saving and resetting shared settings', async () => {
    const onSaved = vi.fn()
    const reader = useReaderSettings({
      seriesId: ref(10),
      chapterId: ref(20),
      isAdmin: ref(true),
      initialSources: { readDirection: 'SERIES' },
      onSaved,
    })

    reader.setSaveAsPublic(true)
    await reader.updateField('readDirection', 'LTR')
    expect(saveReaderSettings).toHaveBeenCalledWith({
      scopeType: 'SERIES',
      scopeId: 10,
      readDirection: 'LTR',
      isPublic: true,
    })
    expect(onSaved).toHaveBeenCalledWith('readDirection', 'SERIES', true)

    await reader.updateField('firstPageSingle', false)
    expect(saveReaderSettings).toHaveBeenCalledWith({
      scopeType: 'CHAPTER',
      scopeId: 20,
      firstPageSingle: false,
      isPublic: true,
    })
    expect(onSaved).toHaveBeenCalledWith('firstPageSingle', 'CHAPTER', true)

    await reader.resetField('readDirection')
    expect(saveReaderSettings).toHaveBeenCalledWith({
      scopeType: 'SERIES',
      scopeId: 10,
      readDirection: null,
      isPublic: true,
    })
  })

  it('never sends isPublic: true for non-admins or device-profile overrides', async () => {
    const userReader = useReaderSettings({
      seriesId: ref(10),
      chapterId: ref(20),
      isAdmin: ref(false),
    })

    userReader.setSaveAsPublic(true)
    expect(userReader.saveAsPublic.value).toBe(false)
    await userReader.updateField('readDirection', 'TB', undefined, true)
    expect(saveReaderSettings).toHaveBeenCalledWith({
      scopeType: 'SERIES',
      scopeId: 10,
      readDirection: 'TB',
    })

    vi.clearAllMocks()

    const adminReader = useReaderSettings({
      seriesId: ref(10),
      chapterId: ref(20),
      isAdmin: ref(true),
    })
    adminReader.setSaveAsPublic(true)
    await adminReader.selectDevice('PHONE')
    await adminReader.updateField('fitMode', 'width')

    expect(saveReaderSettings).toHaveBeenCalledWith({
      scopeType: 'SERIES',
      scopeId: 10,
      fitMode: 'width',
      deviceKey: 'PHONE',
    })
  })
})
