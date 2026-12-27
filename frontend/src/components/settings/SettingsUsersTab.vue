<script setup lang="ts">
import { t } from '@/i18n'
import { AGE_RATING_OPTIONS, formatAccessRating, formatUserRole } from '@/utils/formatters'
import { computed, onMounted, reactive, ref } from 'vue'
import {
  createUser,
  deleteUser,
  getUserLibraryAccess,
  getUserPermissions,
  getUsers,
  updateUser,
  updateUserLibraryAccess,
  updateUserPermissions,
} from '@/api/admin'
import { getLibraries } from '@/api/library'
import { useAuthStore } from '@/stores/auth'
import AppIcon from '@/components/AppIcon.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type { AgeRating, Library, LibraryAccessMode, User, UserPermission, UserRole } from '@/types/models'

const USER_PERMISSIONS: UserPermission[] = [
  'FILE_DOWNLOAD',
  'PAGE_STREAMING',
  'OPDS_ACCESS',
  'KOREADER_SYNC',
  'CHANGE_PASSWORD',
  'BOOKMARK_EDIT',
]

const authStore = useAuthStore()

const users = ref<User[]>([])
const libraries = ref<Library[]>([])
const loading = ref(false)
const submitting = ref(false)
const loadingLibraryAccess = ref(false)
const libraryAccessError = ref<string | null>(null)
const reviewUsers = computed(() => users.value.filter(user => user.libraryAccessMode === 'PENDING'))
const accessMode = ref<LibraryAccessMode>('SELECTED')
const selectedLibraryIds = ref<number[]>([])
const loadingPermissions = ref(false)
const permissionsError = ref<string | null>(null)
const selectedPermissions = ref<UserPermission[]>([])
const errorMessage = ref<string | null>(null)
const noticeMessage = ref<string | null>(null)

const showModal = ref(false)
const userModalRef = ref<HTMLElement | null>(null)
const editingUser = ref<User | null>(null)
const pendingDeleteUser = ref<User | null>(null)
const deletingUser = ref(false)
const deleteUserMessage = computed(() =>
  pendingDeleteUser.value ? t('users.deleteTheAccount', { username: pendingDeleteUser.value.username }) : '',
)

useModalFocusTrap({
  containerRef: userModalRef,
  isOpen: showModal,
  paused: () => pendingDeleteUser.value !== null,
  onEscape: () => {
    if (!submitting.value) {
      showModal.value = false
    }
  },
})
const form = reactive<{
  username: string
  password: string
  role: UserRole
  maxAgeRating: AgeRating
}>({
  username: '',
  password: '',
  role: 'USER',
  maxAgeRating: 'ADULT',
})

async function loadUsers(): Promise<void> {
  loading.value = true
  errorMessage.value = null
  try {
    users.value = await getUsers()
  } catch {
    errorMessage.value = t('users.couldNotLoadUsersAdministratorAccessIsRequired')
  } finally {
    loading.value = false
  }
}

async function loadLibraries(): Promise<void> {
  try {
    libraries.value = await getLibraries()
  } catch {
    libraries.value = []
  }
}

function openCreateModal(): void {
  editingUser.value = null
  form.username = ''
  form.password = ''
  accessMode.value = 'SELECTED'
  form.role = 'USER'
  form.maxAgeRating = 'ADULT'
  selectedLibraryIds.value = []
  libraryAccessError.value = null
  loadingLibraryAccess.value = false
  selectedPermissions.value = []
  permissionsError.value = null
  loadingPermissions.value = false
  showModal.value = true
}

async function openEditModal(user: User): Promise<void> {
  editingUser.value = user
  form.username = user.username
  form.password = ''
  accessMode.value = user.libraryAccessMode ?? 'SELECTED'
  form.role = user.role
  form.maxAgeRating = user.maxAgeRating
  selectedLibraryIds.value = []
  libraryAccessError.value = null
  loadingLibraryAccess.value = true
  selectedPermissions.value = []
  permissionsError.value = null
  loadingPermissions.value = true
  showModal.value = true

  const loadLibraryAccessTask = (async () => {
    try {
      const access = await getUserLibraryAccess(user.id)
      if (editingUser.value?.id !== user.id) return
      accessMode.value = access.mode
      selectedLibraryIds.value = [...access.libraryIds]
    } catch {
      if (editingUser.value?.id !== user.id) return
      libraryAccessError.value = t('users.couldNotLoadLibraryAccess')
    } finally {
      if (editingUser.value?.id === user.id) {
        loadingLibraryAccess.value = false
      }
    }
  })()

  const loadPermissionsTask = (async () => {
    try {
      const res = await getUserPermissions(user.id)
      if (editingUser.value?.id !== user.id) return
      selectedPermissions.value = res.permissions.filter((p): p is UserPermission =>
        USER_PERMISSIONS.includes(p),
      )
    } catch {
      if (editingUser.value?.id !== user.id) return
      permissionsError.value = t('users.couldNotLoadPermissions')
    } finally {
      if (editingUser.value?.id === user.id) {
        loadingPermissions.value = false
      }
    }
  })()

  await Promise.all([loadLibraryAccessTask, loadPermissionsTask])
}

async function handleSubmit(): Promise<void> {
  errorMessage.value = null
  noticeMessage.value = null

  const passwordValue = editingUser.value ? form.password.trim() : form.password
  if ((!editingUser.value || passwordValue.length > 0) && passwordValue.length < 6) {
    errorMessage.value = t('users.passwordLengthError')
    return
  }

  if (accessMode.value === 'PENDING') return
  submitting.value = true
  try {
    if (editingUser.value) {
      const updated = await updateUser(editingUser.value.id, {
        role: form.role,
        maxAgeRating: form.maxAgeRating,
        newPassword: passwordValue || undefined,
      })
      if (!loadingLibraryAccess.value && !libraryAccessError.value) {
        const access = await updateUserLibraryAccess(editingUser.value.id, accessMode.value, selectedLibraryIds.value)
        updated.libraryAccessMode = access.mode
      }
      if (form.role !== 'ADMIN' && !loadingPermissions.value && !permissionsError.value) {
        await updateUserPermissions(editingUser.value.id, selectedPermissions.value)
      }
      users.value = users.value.map((u) => (u.id === updated.id ? updated : u))
      noticeMessage.value = t('users.accountWasUpdated', { username: updated.username })
    } else {
      const created = await createUser({
        username: form.username.trim(),
        libraryAccessMode: accessMode.value,
        libraryIds: selectedLibraryIds.value,
        password: form.password,
        role: form.role,
        maxAgeRating: form.maxAgeRating,
      })
      users.value = [...users.value, created]
      noticeMessage.value = t('users.accountWasCreated', { username: created.username })
    }
    showModal.value = false
  } catch {
    errorMessage.value = t('users.couldNotSaveTheAccountCheckForA')
  } finally {
    submitting.value = false
  }
}

function requestDeleteUser(user: User): void {
  pendingDeleteUser.value = user
}

async function confirmDeleteUser(): Promise<void> {
  const user = pendingDeleteUser.value
  if (!user || deletingUser.value) return
  deletingUser.value = true
  errorMessage.value = null
  noticeMessage.value = null
  try {
    await deleteUser(user.id)
    users.value = users.value.filter((u) => u.id !== user.id)
    noticeMessage.value = t('users.accountWasDeleted', { username: user.username })
    pendingDeleteUser.value = null
  } catch {
    errorMessage.value = t('users.couldNotDeleteTheAccountTheCurrentAccount')
  } finally {
    deletingUser.value = false
  }
}

onMounted(() => {
  void loadUsers()
  void loadLibraries()
})
</script>

<template>
  <div class="space-y-4 text-[var(--text-xs)]">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2 class="text-[var(--text-sm)] font-semibold">{{ t('users.manageUsersAndPermissions') }}</h2>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
          :title="t('common.refresh')"
          :aria-label="t('common.refresh')"
          @click="loadUsers"
        >
          <AppIcon name="refresh" :size="15" />
        </button>
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
          :title="t('users.addUser')"
          :aria-label="t('users.addUser')"
          @click="openCreateModal"
        >
          <AppIcon name="plus" :size="15" />
        </button>
      </div>
    </div>

    <div v-if="reviewUsers.length" class="rounded-[var(--radius-md)] bg-[var(--info-subtle)] p-3">
      <p>{{ t('users.reviewAccess', { count: reviewUsers.length }) }}</p>
      <button v-for="user in reviewUsers" :key="user.id" class="mr-3 underline" @click="openEditModal(user)">
        {{ user.username }}
      </button>
    </div>

    <div
      v-if="noticeMessage"
      class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
      style="
        background-color: var(--info-subtle);
        border-color: var(--info-border);
        color: var(--info-foreground);
      "
    >
      {{ noticeMessage }}
    </div>

    <div
      v-if="errorMessage"
      class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
      style="
        background-color: var(--danger-subtle);
        border-color: var(--danger-border);
        color: var(--danger-foreground);
      "
    >
      {{ errorMessage }}
    </div>

    <div class="rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] overflow-x-auto">
      <table class="w-full text-left border-collapse">
        <thead>
          <tr class="border-b border-[var(--border)] text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            <th class="px-4 py-2.5 font-semibold">{{ t('users.account') }}</th>
            <th class="px-4 py-2.5 font-semibold">{{ t('account.role') }}</th>
            <th class="px-4 py-2.5 font-semibold">{{ t('users.ageRestriction') }}</th>
            <th class="px-4 py-2.5 font-semibold">{{ t('users.opdsKey') }}</th>
            <th class="px-4 py-2.5 font-semibold text-right">{{ t('libraryAdmin.actions') }}</th>
          </tr>
        </thead>
        <tbody class="divide-y divide-[var(--card-border)]">
          <tr v-for="user in users" :key="user.id" class="hover:bg-[var(--card-hover)]">
            <td class="px-4 py-3 font-medium">
              {{ user.username }}
              <span v-if="authStore.user?.id === user.id" class="ml-1 text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('users.currentUser') }}</span>
            </td>
            <td class="px-4 py-3">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border"
                :style="
                  user.role === 'ADMIN'
                    ? {
                        backgroundColor: 'var(--primary-subtle)',
                        color: 'var(--link)',
                        borderColor: 'var(--primary-border)',
                      }
                    : {
                        backgroundColor: 'var(--bg-subtle)',
                        color: 'var(--muted-foreground)',
                        borderColor: 'var(--border)',
                      }
                "
              >
                {{ formatUserRole(user.role) }}
              </span>
            </td>
            <td class="px-4 py-3">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] text-[var(--text-2xs)] border"
                :style="
                  user.maxAgeRating === 'ADULT'
                    ? {
                        backgroundColor: 'var(--danger-subtle)',
                        color: 'var(--danger-foreground)',
                        borderColor: 'var(--danger-border)',
                      }
                    : {
                        backgroundColor: 'var(--bg-subtle)',
                        color: 'var(--muted-foreground)',
                        borderColor: 'var(--border)',
                      }
                "
              >
                {{ formatAccessRating(user.maxAgeRating) }}
              </span>
            </td>
            <td class="px-4 py-3 text-[var(--muted-foreground)]">
              {{ user.hasApiKey ? t('users.issued') : t('users.notIssued') }}
              <span v-if="user.opdsUrlLastUsed" class="block text-[var(--warning-foreground)]">
                {{ t('users.urlLastUsed', { time: new Date(user.opdsUrlLastUsed).toLocaleString() }) }}
              </span>
              <span v-else-if="user.hasApiKey" class="block">{{ t('users.noUrlHistory') }}</span>
            </td>
            <td class="px-4 py-3 text-right">
              <div class="inline-flex items-center gap-1.5">
                <button
                  type="button"
                  class="px-2 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)]"
                  @click="openEditModal(user)"
                >
                  {{ t('common.edit') }}
                </button>
                <button
                  type="button"
                  :disabled="authStore.user?.id === user.id"
                  class="px-2 py-1 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] disabled:opacity-40"
                  @click="requestDeleteUser(user)"
                >
                  {{ t('common.delete') }}
                </button>
              </div>
            </td>
          </tr>
          <tr v-if="!loading && users.length === 0">
            <td colspan="5" class="px-4 py-8 text-center text-[var(--muted-foreground)]">
              {{ t('users.noUsersToDisplay') }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- Create / Edit User Modal -->
    <div
      v-if="showModal"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
      @click.self="!submitting && (showModal = false)"
    >
      <div
        ref="userModalRef"
        role="dialog"
        aria-modal="true"
        :aria-label="editingUser ? t('users.editUser') : t('users.addAUser')"
        class="w-full max-w-md max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">
            {{ editingUser ? t('users.editUserLabel', { username: editingUser.username }) : t('users.addAUser') }}
          </h3>
          <button
            type="button"
            :aria-label="t('common.close')"
            class="w-7 h-7 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] flex items-center justify-center text-[var(--muted-foreground)]"
            @click="showModal = false"
          >
            ✕
          </button>
        </div>

        <form class="space-y-3" @submit.prevent="handleSubmit">
          <div v-if="!editingUser" class="space-y-1">
            <label for="user-modal-username" class="block text-[var(--muted-foreground)]">{{ t('users.accountUsername') }}</label>
            <input
              id="user-modal-username"
              v-model="form.username"
              type="text"
              required
              placeholder="reader1"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="space-y-1">
            <label for="user-modal-password" class="block text-[var(--muted-foreground)]">
              {{ editingUser ? t('users.newPasswordOnlyEnterToChange') : t('common.password') }}
            </label>
            <input
              id="user-modal-password"
              v-model="form.password"
              type="password"
              :required="!editingUser"
              minlength="6"
              :placeholder="t('users.atLeast6Characters')"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label for="user-modal-role" class="block text-[var(--muted-foreground)]">{{ t('account.role') }}</label>
              <select
                id="user-modal-role"
                v-model="form.role"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="USER">{{ t('users.user') }}</option>
                <option value="ADMIN">{{ t('users.administrator') }}</option>
              </select>
            </div>
            <div class="space-y-1">
              <label for="user-modal-age-rating" class="block text-[var(--muted-foreground)]">{{ t('users.ageRestriction') }}</label>
              <select
                id="user-modal-age-rating"
                v-model="form.maxAgeRating"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option v-for="option in AGE_RATING_OPTIONS" :key="option.value" :value="option.value">
                  {{ formatAccessRating(option.value) }}
                </option>
              </select>
            </div>
          </div>

          <fieldset class="space-y-2 border-t border-[var(--card-border)] pt-3">
            <legend class="text-[var(--muted-foreground)]">{{ t('users.libraryAccess') }}</legend>
            <p v-if="loadingLibraryAccess" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              {{ t('users.loadingLibraryAccess') }}
            </p>
            <p v-else-if="libraryAccessError" class="text-[var(--text-2xs)] text-[var(--danger-foreground)]">
              {{ libraryAccessError }}
            </p>
            <template v-else>
              <p v-if="form.role === 'ADMIN'">{{ t('users.adminAccess') }}</p>
              <select v-model="accessMode" :aria-label="t('users.libraryAccess')" class="w-full h-8 px-2 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]">
                <option disabled value="PENDING">{{ t('users.pendingAccess') }}</option>
                <option value="SELECTED">{{ t('users.selectedAccess') }}</option>
                <option value="ALL">{{ t('users.allLibrariesAllowed') }}</option>
              </select>
              <p v-if="accessMode === 'SELECTED' && libraries.length === 0" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                {{ t('users.noLibrariesAvailable') }}
              </p>
              <template v-else-if="accessMode === 'SELECTED'">
                <div class="max-h-36 overflow-y-auto space-y-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] p-2">
                  <label
                    v-for="lib in libraries"
                    :key="lib.id"
                    class="flex items-center gap-2 cursor-pointer select-none"
                  >
                    <input
                      v-model="selectedLibraryIds"
                      type="checkbox"
                      :value="lib.id"
                      class="rounded border-[var(--border)]"
                    />
                    <span class="truncate">{{ lib.name }}</span>
                  </label>
                </div>
                <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                  {{
                    selectedLibraryIds.length === 0
                      ? t('users.noneAllowed')
                      : t('users.selectedLibrariesCount', { count: selectedLibraryIds.length })
                  }}
                </p>
              </template>
            </template>
          </fieldset>

          <fieldset v-if="editingUser" class="space-y-2 border-t border-[var(--card-border)] pt-3">
            <legend class="text-[var(--muted-foreground)]">{{ t('users.permissions') }}</legend>
            <p v-if="form.role === 'ADMIN'" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              {{ t('users.adminHasAllPermissions') }}
            </p>
            <p v-else-if="loadingPermissions" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              {{ t('users.loadingPermissions') }}
            </p>
            <p v-else-if="permissionsError" class="text-[var(--text-2xs)] text-[var(--danger-foreground)]">
              {{ permissionsError }}
            </p>
            <div
              v-if="form.role === 'ADMIN' || (!loadingPermissions && !permissionsError)"
              class="space-y-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] p-2"
              :class="{ 'opacity-60': form.role === 'ADMIN' }"
            >
              <label
                v-for="perm in USER_PERMISSIONS"
                :key="perm"
                class="flex items-start gap-2 select-none"
                :class="form.role === 'ADMIN' ? 'cursor-not-allowed' : 'cursor-pointer'"
              >
                <input
                  v-if="form.role === 'ADMIN'"
                  type="checkbox"
                  checked
                  disabled
                  class="mt-0.5 rounded border-[var(--border)]"
                />
                <input
                  v-else
                  v-model="selectedPermissions"
                  type="checkbox"
                  :value="perm"
                  class="mt-0.5 rounded border-[var(--border)]"
                />
                <span class="min-w-0">
                  <span class="block font-medium">{{ t(`users.permissionLabels.${perm}`) }}</span>
                  <span class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                    {{ t(`users.permissionDescriptions.${perm}`) }}
                  </span>
                </span>
              </label>
            </div>
          </fieldset>

          <div class="flex justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
              @click="showModal = false"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="submit"
              :disabled="submitting || loadingLibraryAccess || loadingPermissions || accessMode === 'PENDING'"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
            >
              {{ submitting ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>
      </div>
    </div>

    <ConfirmModal
      :open="pendingDeleteUser !== null"
      :title="t('users.deleteUser')"
      :message="deleteUserMessage"
      :confirm-label="t('common.delete')"
      :danger="true"
      :loading="deletingUser"
      @confirm="confirmDeleteUser"
      @cancel="!deletingUser && (pendingDeleteUser = null)"
    />
  </div>
</template>
