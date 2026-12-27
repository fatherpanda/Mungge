import apiClient from './client'
import type {
  ReaderScopeType,
  ReaderDeviceKey,
  ReaderSettingsUpsertPayload,
  ResolvedReaderSettings,
  ResolvedReaderSettingsResponse,
} from '@/types/models'

export async function resolveReaderSettings(
  chapterId: number,
  deviceKey?: ReaderDeviceKey,
): Promise<ResolvedReaderSettingsResponse | ResolvedReaderSettings> {
  const { data } = await apiClient.get<ResolvedReaderSettingsResponse | ResolvedReaderSettings>(
    '/reader-settings/resolve',
    { params: { chapterId, deviceKey } },
  )
  return data
}

export async function saveReaderSettings(payload: ReaderSettingsUpsertPayload): Promise<void> {
  await apiClient.put('/reader-settings', payload)
}

export async function saveReaderDraft(changes: ReaderSettingsUpsertPayload[]): Promise<void> {
  await apiClient.put('/reader-settings/batch', { changes })
}

export async function deleteReaderSettings(params: {
  scopeType: ReaderScopeType
  scopeId: number
  isPublic?: boolean
  deviceKey?: ReaderDeviceKey
}): Promise<void> {
  await apiClient.delete('/reader-settings', { params })
}
