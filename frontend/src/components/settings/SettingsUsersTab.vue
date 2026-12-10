<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { createUser, deleteUser, getUsers, updateUser } from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import AppIcon from '@/components/AppIcon.vue'
import ConfirmModal from '@/components/ConfirmModal.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type { AgeRating, User, UserRole } from '@/types/models'

const authStore = useAuthStore()

const users = ref<User[]>([])
const loading = ref(false)
const submitting = ref(false)
const errorMessage = ref<string | null>(null)
const noticeMessage = ref<string | null>(null)

const showModal = ref(false)
const userModalRef = ref<HTMLElement | null>(null)
const editingUser = ref<User | null>(null)
const pendingDeleteUser = ref<User | null>(null)
const deletingUser = ref(false)
const deleteUserMessage = computed(() =>
  pendingDeleteUser.value ? `"${pendingDeleteUser.value.username}" 계정을 삭제하시겠습니까?` : '',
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
    errorMessage.value = '사용자 목록을 불러오지 못했습니다. (관리자 권한 필요)'
  } finally {
    loading.value = false
  }
}

function openCreateModal(): void {
  editingUser.value = null
  form.username = ''
  form.password = ''
  form.role = 'USER'
  form.maxAgeRating = 'ADULT'
  showModal.value = true
}

function openEditModal(user: User): void {
  editingUser.value = user
  form.username = user.username
  form.password = ''
  form.role = user.role
  form.maxAgeRating = user.maxAgeRating
  showModal.value = true
}

async function handleSubmit(): Promise<void> {
  submitting.value = true
  errorMessage.value = null
  noticeMessage.value = null
  try {
    if (editingUser.value) {
      const updated = await updateUser(editingUser.value.id, {
        role: form.role,
        maxAgeRating: form.maxAgeRating,
        newPassword: form.password.trim() || undefined,
      })
      users.value = users.value.map((u) => (u.id === updated.id ? updated : u))
      noticeMessage.value = `"${updated.username}" 계정 정보가 수정되었습니다.`
    } else {
      const created = await createUser({
        username: form.username.trim(),
        password: form.password,
        role: form.role,
        maxAgeRating: form.maxAgeRating,
      })
      users.value = [...users.value, created]
      noticeMessage.value = `"${created.username}" 계정이 생성되었습니다.`
    }
    showModal.value = false
  } catch {
    errorMessage.value = '사용자 저장에 실패했습니다. (중복 아이디 또는 입력값 확인)'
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
    noticeMessage.value = `"${user.username}" 계정이 삭제되었습니다.`
    pendingDeleteUser.value = null
  } catch {
    errorMessage.value = '사용자 삭제에 실패했습니다. (본인 또는 마지막 관리자 삭제 불가)'
  } finally {
    deletingUser.value = false
  }
}

onMounted(() => {
  void loadUsers()
})
</script>

<template>
  <div class="space-y-4 text-[var(--text-xs)]">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2 class="text-[var(--text-sm)] font-semibold">사용자 · 권한 관리</h2>
      <div class="flex items-center gap-2">
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
          title="새로고침"
          aria-label="새로고침"
          @click="loadUsers"
        >
          <AppIcon name="refresh" :size="15" />
        </button>
        <button
          type="button"
          class="w-8 h-8 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
          title="사용자 추가"
          aria-label="사용자 추가"
          @click="openCreateModal"
        >
          <AppIcon name="plus" :size="15" />
        </button>
      </div>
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
            <th class="px-4 py-2.5 font-semibold">계정</th>
            <th class="px-4 py-2.5 font-semibold">역할</th>
            <th class="px-4 py-2.5 font-semibold">연령 제한</th>
            <th class="px-4 py-2.5 font-semibold">OPDS 키</th>
            <th class="px-4 py-2.5 font-semibold text-right">작업</th>
          </tr>
        </thead>
        <tbody class="divide-y divide-[var(--card-border)]">
          <tr v-for="user in users" :key="user.id" class="hover:bg-[var(--card-hover)]">
            <td class="px-4 py-3 font-medium">
              {{ user.username }}
              <span v-if="authStore.user?.id === user.id" class="ml-1 text-[var(--text-2xs)] text-[var(--muted-foreground)]">(나)</span>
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
                {{ user.role }}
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
                {{ user.maxAgeRating }}
              </span>
            </td>
            <td class="px-4 py-3 text-[var(--muted-foreground)]">
              {{ user.hasApiKey ? '발급됨' : '미발급' }}
            </td>
            <td class="px-4 py-3 text-right">
              <div class="inline-flex items-center gap-1.5">
                <button
                  type="button"
                  class="px-2 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)]"
                  @click="openEditModal(user)"
                >
                  편집
                </button>
                <button
                  type="button"
                  :disabled="authStore.user?.id === user.id"
                  class="px-2 py-1 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] disabled:opacity-40"
                  @click="requestDeleteUser(user)"
                >
                  삭제
                </button>
              </div>
            </td>
          </tr>
          <tr v-if="!loading && users.length === 0">
            <td colspan="5" class="px-4 py-8 text-center text-[var(--muted-foreground)]">
              표시할 사용자가 없습니다.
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
        :aria-label="editingUser ? '사용자 편집' : '새 사용자 추가'"
        class="w-full max-w-md rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 class="text-[var(--text-sm)] font-semibold">
            {{ editingUser ? `사용자 편집 (${editingUser.username})` : '새 사용자 추가' }}
          </h3>
          <button
            type="button"
            aria-label="닫기"
            class="w-7 h-7 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] flex items-center justify-center text-[var(--muted-foreground)]"
            @click="showModal = false"
          >
            ✕
          </button>
        </div>

        <form class="space-y-3" @submit.prevent="handleSubmit">
          <div v-if="!editingUser" class="space-y-1">
            <label for="user-modal-username" class="block text-[var(--muted-foreground)]">계정 아이디</label>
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
              {{ editingUser ? '새 비밀번호 (변경 시에만 입력)' : '비밀번호' }}
            </label>
            <input
              id="user-modal-password"
              v-model="form.password"
              type="password"
              :required="!editingUser"
              minlength="4"
              placeholder="4자 이상"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label for="user-modal-role" class="block text-[var(--muted-foreground)]">역할</label>
              <select
                id="user-modal-role"
                v-model="form.role"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="USER">USER (일반)</option>
                <option value="ADMIN">ADMIN (관리자)</option>
              </select>
            </div>
            <div class="space-y-1">
              <label for="user-modal-age-rating" class="block text-[var(--muted-foreground)]">연령 제한</label>
              <select
                id="user-modal-age-rating"
                v-model="form.maxAgeRating"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="EVERYONE">EVERYONE</option>
                <option value="TEEN">TEEN (12+)</option>
                <option value="MATURE">MATURE (15+)</option>
                <option value="ADULT">ADULT (19+)</option>
              </select>
            </div>
          </div>

          <div class="flex justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
              @click="showModal = false"
            >
              취소
            </button>
            <button
              type="submit"
              :disabled="submitting"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
            >
              {{ submitting ? '저장 중...' : '저장' }}
            </button>
          </div>
        </form>
      </div>
    </div>

    <ConfirmModal
      :open="pendingDeleteUser !== null"
      title="사용자 삭제"
      :message="deleteUserMessage"
      confirm-label="삭제"
      :danger="true"
      :loading="deletingUser"
      @confirm="confirmDeleteUser"
      @cancel="!deletingUser && (pendingDeleteUser = null)"
    />
  </div>
</template>
