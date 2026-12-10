import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import type { LoginPayload, SetupAdminPayload } from '@/api/auth'
import { useLibraryStore } from '@/stores/library'
import type { LibraryViewMode, User } from '@/types/models'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<User | null>(null)
  const setupRequired = ref(false)
  const initialized = ref(false)
  const loading = ref(false)

  const isAuthenticated = computed(() => user.value !== null)
  const isAdmin = computed(() => user.value?.role === 'ADMIN')
  const defaultLibraryView = computed<LibraryViewMode>(() => user.value?.defaultLibraryView ?? 'grid')

  async function checkStatus(): Promise<boolean> {
    loading.value = true
    try {
      const status = await authApi.getAuthStatus()
      setupRequired.value = status.setupRequired
      if (status.authenticated && status.user) {
        user.value = status.user
      } else if (status.authenticated) {
        user.value = await authApi.getMe()
      } else {
        user.value = null
      }
      return user.value !== null
    } catch {
      user.value = null
      return false
    } finally {
      initialized.value = true
      loading.value = false
    }
  }

  async function fetchMe(): Promise<User | null> {
    loading.value = true
    try {
      const me = await authApi.getMe()
      user.value = me
      return me
    } catch {
      user.value = null
      return null
    } finally {
      initialized.value = true
      loading.value = false
    }
  }

  async function setupAdmin(payload: SetupAdminPayload): Promise<User> {
    loading.value = true
    try {
      const created = await authApi.setupAdmin(payload)
      user.value = created
      setupRequired.value = false
      initialized.value = true
      return created
    } finally {
      loading.value = false
    }
  }

  async function login(payload: LoginPayload): Promise<User> {
    loading.value = true
    try {
      const loggedIn = await authApi.login(payload)
      user.value = loggedIn
      setupRequired.value = false
      initialized.value = true
      return loggedIn
    } finally {
      loading.value = false
    }
  }

  async function logout(): Promise<void> {
    try {
      await authApi.logout()
    } finally {
      clearSession()
    }
  }

  async function updateDefaultLibraryView(mode: LibraryViewMode): Promise<void> {
    const currentUser = user.value
    await authApi.updateDefaultLibraryView(mode)
    if (currentUser && user.value?.id === currentUser.id) {
      user.value.defaultLibraryView = mode
    }
  }

  function clearSession(): void {
    user.value = null
    useLibraryStore().reset()
  }

  return {
    user,
    setupRequired,
    initialized,
    loading,
    isAuthenticated,
    isAdmin,
    defaultLibraryView,
    checkStatus,
    fetchMe,
    setupAdmin,
    login,
    logout,
    updateDefaultLibraryView,
    clearSession,
  }
})
