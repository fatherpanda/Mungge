import apiClient from './client'
import type {
  ReaderScopeType,
  ReaderSettingsUpsertPayload,
  ResolvedReaderSettings,
  ResolvedReaderSettingsResponse,
} from '@/types/models'

export async function resolveReaderSettings(
  chapterId: number,
): Promise<ResolvedReaderSettingsResponse | ResolvedReaderSettings> {
  const { data } = await apiClient.get<ResolvedReaderSettingsResponse | ResolvedReaderSettings>(
    '/reader-settings/resolve',
    { params: { chapterId } },
  )
  return data
}

export async function saveReaderSettings(payload: ReaderSettingsUpsertPayload): Promise<void> {
  await apiClient.put('/reader-settings', payload)
}

export async function deleteReaderSettings(params: {
  scopeType: ReaderScopeType
  scopeId: number
  isPublic?: boolean
}): Promise<void> {
  await apiClient.delete('/reader-settings', { params })
}
