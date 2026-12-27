import apiClient from './client'
import type { AuthStatusResponse, LibraryViewMode, User } from '@/types/models'

export interface LoginPayload {
  username: string
  password: string
}

export interface SetupAdminPayload {
  username: string
  password: string
}

export async function getAuthStatus(): Promise<AuthStatusResponse> {
  const { data } = await apiClient.get<AuthStatusResponse>('/auth/status')
  return data
}

export async function setupAdmin(payload: SetupAdminPayload): Promise<User> {
  const { data } = await apiClient.post<User>('/auth/setup', payload)
  return data
}

export async function login(payload: LoginPayload): Promise<User> {
  const { data } = await apiClient.post<User>('/auth/login', payload)
  return data
}

export async function logout(): Promise<void> {
  await apiClient.post('/auth/logout')
}

export type ReaderService = 'OPDS' | 'MIHON' | 'KOREADER'

export async function issueReaderKey(service: ReaderService): Promise<string> {
  const { data } = await apiClient.post<{ apiKey: string }>(`/auth/keys/${service}`)
  return data.apiKey
}

export async function revokeReaderKey(service: ReaderService): Promise<void> {
  await apiClient.delete(`/auth/keys/${service}`)
}

export async function getMe(): Promise<User> {
  const { data } = await apiClient.get<User>('/auth/me')
  return data
}

export async function updateDefaultLibraryView(defaultLibraryView: LibraryViewMode): Promise<void> {
  await apiClient.put('/auth/me/default-library-view', { defaultLibraryView })
}

export async function changePassword(
  currentPassword: string,
  newPassword: string,
): Promise<{ message: string }> {
  const { data } = await apiClient.put<{ message: string }>('/auth/password', {
    currentPassword,
    newPassword,
  })
  return data
}
