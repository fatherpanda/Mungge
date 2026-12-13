import { ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { saveReaderSettings } from '@/api/reader'
import { useReaderSettings } from '@/composables/useReaderSettings'

vi.mock('@/api/reader', () => ({ saveReaderSettings: vi.fn() }))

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
