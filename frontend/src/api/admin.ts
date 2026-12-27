import apiClient from './client'
import type {
  BackupItem,
  CacheStatusResponse,
  DirectoryBrowseResponse,
  DuplicatesResponse,
  GDriveConfigResponse,
  GDriveConfigSavePayload,
  GDriveFolder,
  GDriveFolderSelectPayload,
  GDriveFolderSelectResponse,
  GDriveStatusResponse,
  GDriveTestResponse,
  IngestJob,
  LibraryAccessMode,
  User,
  UserPermission,
} from '@/types/models'

export async function getGDriveStatus(): Promise<GDriveStatusResponse> {
  const { data } = await apiClient.get<GDriveStatusResponse>('/admin/gdrive/status')
  return data
}

export async function getGDriveConfig(): Promise<GDriveConfigResponse> {
  const { data } = await apiClient.get<GDriveConfigResponse>('/admin/gdrive/config')
  return data
}

export async function saveGDriveConfig(
  payload: GDriveConfigSavePayload,
): Promise<GDriveConfigResponse> {
  const { data } = await apiClient.put<GDriveConfigResponse>('/admin/gdrive/config', payload)
  return data
}

export async function getGDriveAuthUrl(): Promise<{ url: string }> {
  const { data } = await apiClient.get<{ url: string }>('/admin/gdrive/auth-url')
  return data
}

export async function disconnectGDrive(
  restoreToLocal: boolean,
): Promise<{ disconnected: boolean; restoredCount: number }> {
  const { data } = await apiClient.post<{ disconnected: boolean; restoredCount: number }>(
    '/admin/gdrive/disconnect',
    { restoreToLocal },
  )
  return data
}

export async function testGDriveConnection(): Promise<GDriveTestResponse> {
  const { data } = await apiClient.post<GDriveTestResponse>('/admin/gdrive/test')
  return data
}

export async function getGDriveFolders(): Promise<GDriveFolder[]> {
  const { data } = await apiClient.get<GDriveFolder[]>('/admin/gdrive/folders')
  return data
}

export async function selectGDriveFolder(
  payload: GDriveFolderSelectPayload,
): Promise<GDriveFolderSelectResponse> {
  const { data } = await apiClient.put<GDriveFolderSelectResponse>('/admin/gdrive/folder', payload)
  return data
}

export async function getCacheStatus(): Promise<CacheStatusResponse> {
  const { data } = await apiClient.get<CacheStatusResponse>('/admin/cache/status')
  return data
}

export async function evictCache(mode: 'normal' | 'all' = 'normal'): Promise<void> {
  await apiClient.post('/admin/cache/evict', { mode })
}

export interface IngestJobsQueryParams {
  limit?: number
  offset?: number
}

export async function getIngestJobs(params?: IngestJobsQueryParams): Promise<IngestJob[]> {
  const { data } = await apiClient.get<IngestJob[]>('/admin/ingest/jobs', {
    params: params
      ? {
          limit: params.limit,
          offset: params.offset,
        }
      : undefined,
  })
  return data
}

export async function retryIngestJob(jobId: number): Promise<Record<string, unknown>> {
  const { data } = await apiClient.post<Record<string, unknown>>(`/admin/ingest/jobs/${jobId}/retry`)
  return data
}

export async function getDuplicates(): Promise<DuplicatesResponse> {
  const { data } = await apiClient.get<DuplicatesResponse>('/admin/duplicates')
  return data
}

export async function getBackups(): Promise<BackupItem[]> {
  const { data } = await apiClient.get<BackupItem[]>('/admin/backups')
  return data
}

export async function runBackupNow(): Promise<BackupItem> {
  const { data } = await apiClient.post<BackupItem>('/admin/backups/run')
  return data
}

export async function getUsers(): Promise<User[]> {
  const { data } = await apiClient.get<User[]>('/admin/users')
  return data
}

export async function createUser(payload: {
  libraryAccessMode: Exclude<LibraryAccessMode, 'PENDING'>
  libraryIds: number[]
  username: string
  password: string
  role: 'ADMIN' | 'USER'
  maxAgeRating: 'EVERYONE' | 'TEEN' | 'MATURE' | 'ADULT'
}): Promise<User> {
  const { data } = await apiClient.post<User>('/admin/users', payload)
  return data
}

export async function updateUser(
  id: number,
  payload: {
    role?: 'ADMIN' | 'USER'
    maxAgeRating?: 'EVERYONE' | 'TEEN' | 'MATURE' | 'ADULT'
    newPassword?: string
  },
): Promise<User> {
  const { data } = await apiClient.put<User>(`/admin/users/${id}`, payload)
  return data
}

export async function deleteUser(id: number): Promise<void> {
  await apiClient.delete(`/admin/users/${id}`)
}

interface LibraryAccess {
  mode: LibraryAccessMode
  libraryIds: number[]
}

export async function getUserLibraryAccess(userId: number): Promise<LibraryAccess> {
  const { data } = await apiClient.get<LibraryAccess>(`/admin/users/${userId}/library-access`)
  return data
}

export async function updateUserLibraryAccess(
  userId: number,
  mode: Exclude<LibraryAccessMode, 'PENDING'>,
  libraryIds: number[],
): Promise<LibraryAccess> {
  const { data } = await apiClient.put<LibraryAccess>(`/admin/users/${userId}/library-access`, {
    mode,
    libraryIds,
  })
  return data
}

export async function getUserPermissions(userId: number): Promise<{ permissions: UserPermission[] }> {
  const { data } = await apiClient.get<{ permissions: UserPermission[] }>(`/admin/users/${userId}/permissions`)
  return data
}

export async function updateUserPermissions(
  userId: number,
  permissions: UserPermission[],
): Promise<{ permissions: UserPermission[] }> {
  const { data } = await apiClient.put<{ permissions: UserPermission[] }>(`/admin/users/${userId}/permissions`, {
    permissions,
  })
  return data
}

export async function regenerateOpdsApiKey(): Promise<{ apiKey: string; opdsUrl: string }> {
  const { data } = await apiClient.post<{ apiKey: string; opdsUrl: string }>('/auth/opds-key')
  return data
}

/**
 * NAS(서버) 내부 디렉터리 목록을 조회합니다.
 */
export async function browseDirectories(path?: string): Promise<DirectoryBrowseResponse> {
  const { data } = await apiClient.get<DirectoryBrowseResponse>('/admin/filesystem/dirs', {
    params: path ? { path } : undefined,
  })
  return data
}
