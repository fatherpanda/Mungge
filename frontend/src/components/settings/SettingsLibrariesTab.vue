<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { previewSourceCleanup } from '@/api/library'
import { useLibraryStore } from '@/stores/library'
import AppIcon from '@/components/AppIcon.vue'
import LibraryFormModal from '@/components/settings/LibraryFormModal.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type {
  Library,
  LibraryScanReport,
  LibraryType,
  LibraryUpsertPayload,
  SourceCleanupTarget,
} from '@/types/models'

const libraryStore = useLibraryStore()

const showModal = ref(false)
const editingLibrary = ref<Library | null>(null)
const cleanupModalRef = ref<HTMLElement | null>(null)
const scanReportModalRef = ref<HTMLElement | null>(null)
const deleteModalRef = ref<HTMLElement | null>(null)
const submitting = ref(false)
const scanningId = ref<number | null>(null)
const bulkRunning = ref(false)
const showBulkMenu = ref(false)
const selectedIds = ref<number[]>([])
const feedback = ref<string | null>(null)
const deleteTargetIds = ref<number[] | null>(null)
const deleteConfirmTitle = ref('')
const deleteRemoteFiles = ref(false)
const deletingLibraries = ref(false)
const modalFeedback = ref<string | null>(null)
const previewing = ref(false)
const cleanupPreview = ref<{ targets: SourceCleanupTarget[]; pendingSave?: LibraryUpsertPayload } | null>(null)
const scanReports = ref<{
  id: number
  name: string
  report?: LibraryScanReport
  error?: string
}[]>([])
const cleanupSections = [
  { status: 'READY', label: '바로 정리할 수 있는 원본' },
  { status: 'AFTER_INGEST', label: '등록에 성공하면 정리할 원본' },
] as const

const allSelected = computed(
  () =>
    libraryStore.libraries.length > 0 &&
    libraryStore.libraries.every((lib) => selectedIds.value.includes(lib.id)),
)

const someSelected = computed(
  () => selectedIds.value.length > 0 && !allSelected.value,
)

function getLibraryFolders(lib: Library): string[] {
  if (lib.watchPaths && lib.watchPaths.length > 0) {
    return lib.watchPaths
  }
  return lib.watchPath ? [lib.watchPath] : []
}

function formatLibraryType(type: LibraryType): string {
  if (type === 'MANGA') return '만화'
  if (type === 'COMIC') return '코믹스'
  if (type === 'WEBTOON') return '웹툰'
  return type
}

function formatRelativeTime(isoString?: string | null): string {
  if (!isoString) return '스캔 안 됨'
  const date = new Date(isoString)
  if (Number.isNaN(date.getTime())) return '스캔 안 됨'
  const diffSec = Math.max(0, Math.floor((Date.now() - date.getTime()) / 1000))
  if (diffSec < 60) return '방금 전'
  const diffMin = Math.floor(diffSec / 60)
  if (diffMin < 60) return `${diffMin}분 전`
  const diffHour = Math.floor(diffMin / 60)
  if (diffHour < 24) return `${diffHour}시간 전`
  const diffDay = Math.floor(diffHour / 24)
  return `${diffDay}일 전`
}

function toggleSelectAll(): void {
  if (allSelected.value) {
    selectedIds.value = []
  } else {
    selectedIds.value = libraryStore.libraries.map((lib) => lib.id)
  }
}

function toggleSelect(id: number): void {
  if (selectedIds.value.includes(id)) {
    selectedIds.value = selectedIds.value.filter((item) => item !== id)
  } else {
    selectedIds.value = [...selectedIds.value, id]
  }
}

function openCreateModal(): void {
  editingLibrary.value = null
  modalFeedback.value = null
  showModal.value = true
}

function openEditModal(lib: Library): void {
  editingLibrary.value = lib
  modalFeedback.value = null
  showModal.value = true
}

function closeModal(): void {
  if (submitting.value || previewing.value) return
  showModal.value = false
}

async function showCleanupPreview(paths: string[], pendingSave?: LibraryUpsertPayload): Promise<void> {
  if (previewing.value) return
  previewing.value = true
  modalFeedback.value = null
  try {
    const targets = await previewSourceCleanup(editingLibrary.value?.id ?? null, pendingSave?.watchPaths ?? paths)
    cleanupPreview.value = { targets, pendingSave }
  } catch {
    modalFeedback.value = '정리 대상을 불러오지 못했습니다. 감시 폴더 경로를 확인해 주세요.'
  } finally {
    previewing.value = false
  }
}

async function handleSubmit(payload: LibraryUpsertPayload): Promise<void> {
  if (submitting.value || previewing.value) return
  const normalizedPaths = payload.watchPaths ?? []
  const original = editingLibrary.value
  if (payload.deleteSourceAfterIngest && (!original?.deleteSourceAfterIngest ||
      original.defaultStorageType !== payload.defaultStorageType ||
      JSON.stringify(getLibraryFolders(original)) !== JSON.stringify(normalizedPaths))) {
    await showCleanupPreview(normalizedPaths, payload)
    return
  }
  await persistLibrary(payload)
}

async function confirmCleanupSettings(): Promise<void> {
  const payload = cleanupPreview.value?.pendingSave
  if (payload) await persistLibrary(payload)
}

async function persistLibrary(payload: LibraryUpsertPayload): Promise<void> {
  if (submitting.value) return
  submitting.value = true
  modalFeedback.value = null
  feedback.value = null
  try {
    if (editingLibrary.value !== null) {
      await libraryStore.updateLibrary(editingLibrary.value.id, payload)
      feedback.value =
        payload.defaultStorageType === 'GDRIVE_ENC'
          ? '라이브러리가 수정되었습니다. 미연동 파일의 Google Drive 암호화 업로드가 백그라운드에서 시작됩니다.'
          : '라이브러리가 수정되었습니다.'
    } else {
      await libraryStore.createLibrary(payload)
      feedback.value = '새 라이브러리가 추가되었습니다.'
    }
    cleanupPreview.value = null
    showModal.value = false
  } catch {
    cleanupPreview.value = null
    modalFeedback.value = '라이브러리 저장에 실패했습니다.'
  } finally {
    submitting.value = false
  }
}

async function scanOne(id: number): Promise<(typeof scanReports.value)[number]> {
  const name = libraryStore.libraries.find(lib => lib.id === id)?.name ?? `라이브러리 ${id}`
  try {
    return { id, name, report: await libraryStore.triggerScan(id) }
  } catch {
    return { id, name, error: '스캔 결과를 가져오지 못했습니다.' }
  }
}

async function handleScan(id: number): Promise<void> {
  if (scanningId.value !== null || bulkRunning.value) return
  scanningId.value = id
  feedback.value = null
  try {
    scanReports.value = [await scanOne(id)]
    await libraryStore.fetchLibraries().catch(() => {})
  } finally {
    scanningId.value = null
  }
}

function handleDelete(lib: Library): void {
  deleteRemoteFiles.value = false
  deleteConfirmTitle.value = `"${lib.name}" 라이브러리를 삭제하시겠습니까?`
  deleteTargetIds.value = [lib.id]
}

async function handleBulkScan(targetIds: number[]): Promise<void> {
  showBulkMenu.value = false
  if (targetIds.length === 0 || scanningId.value !== null || bulkRunning.value) return
  bulkRunning.value = true
  feedback.value = null
  try {
    const results: typeof scanReports.value = []
    for (const id of targetIds) {
      results.push(await scanOne(id))
    }
    scanReports.value = results
    await libraryStore.fetchLibraries().catch(() => {})
  } finally {
    bulkRunning.value = false
  }
}

function handleBulkDelete(): void {
  showBulkMenu.value = false
  if (selectedIds.value.length === 0) return
  deleteRemoteFiles.value = false
  deleteConfirmTitle.value = `선택한 ${selectedIds.value.length}개의 라이브러리를 삭제하시겠습니까?`
  deleteTargetIds.value = [...selectedIds.value]
}

async function confirmDeleteLibraries(): Promise<void> {
  if (!deleteTargetIds.value || deleteTargetIds.value.length === 0) return
  deletingLibraries.value = true
  feedback.value = null
  try {
    for (const id of deleteTargetIds.value) {
      await libraryStore.removeLibrary(id, deleteRemoteFiles.value)
      selectedIds.value = selectedIds.value.filter((item) => item !== id)
    }
    feedback.value =
      deleteTargetIds.value.length > 1
        ? '선택한 라이브러리가 삭제되었습니다.'
        : '라이브러리가 삭제되었습니다.'
    deleteTargetIds.value = null
  } catch {
    feedback.value = '라이브러리 삭제에 실패했습니다.'
  } finally {
    deletingLibraries.value = false
  }
}

useModalFocusTrap({
  containerRef: cleanupModalRef,
  isOpen: () => Boolean(cleanupPreview.value),
  onEscape: () => {
    if (!submitting.value) cleanupPreview.value = null
  },
})

useModalFocusTrap({
  containerRef: scanReportModalRef,
  isOpen: () => scanReports.value.length > 0,
  onEscape: () => {
    scanReports.value = []
  },
})

useModalFocusTrap({
  containerRef: deleteModalRef,
  isOpen: () => Boolean(deleteTargetIds.value),
  onEscape: () => {
    if (!deletingLibraries.value) deleteTargetIds.value = null
  },
})

function handleGlobalKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && showBulkMenu.value) {
    showBulkMenu.value = false
  }
}

onMounted(() => {
  void libraryStore.fetchLibraries().catch(() => {})
  window.addEventListener('keydown', handleGlobalKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleGlobalKeydown)
})
</script>

<template>
  <div class="space-y-4 text-[var(--text-xs)]">
    <!-- Kavita-style Header -->
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2 class="text-[var(--text-base)] font-semibold">라이브러리</h2>

      <div class="flex items-center gap-2">
        <!-- Bulk Actions Dropdown -->
        <div class="relative">
          <button
            type="button"
            :disabled="bulkRunning || scanningId !== null || libraryStore.libraries.length === 0"
            class="h-8 px-3 rounded-[var(--radius-sm)] border border-[var(--primary-border)] bg-[var(--card)] hover:bg-[var(--card-hover)] font-medium inline-flex items-center gap-1.5 disabled:opacity-50"
            @click="showBulkMenu = !showBulkMenu"
          >
            <span>{{ bulkRunning ? '처리 중...' : '일괄 작업' }}</span>
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="currentColor" class="w-3.5 h-3.5">
              <path d="M12 7a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 7a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 7a2 2 0 1 0 0-4 2 2 0 0 0 0 4z" />
            </svg>
          </button>

          <div
            v-if="showBulkMenu"
            class="absolute right-0 mt-1.5 w-44 rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--card)] shadow-lg py-1 z-20"
          >
            <button
              type="button"
              :disabled="selectedIds.length === 0"
              class="w-full px-3 py-1.5 text-left hover:bg-[var(--card-hover)] disabled:opacity-40"
              @click="handleBulkScan(selectedIds)"
            >
              선택 항목 스캔 ({{ selectedIds.length }})
            </button>
            <button
              type="button"
              class="w-full px-3 py-1.5 text-left hover:bg-[var(--card-hover)]"
              @click="handleBulkScan(libraryStore.libraries.map((l) => l.id))"
            >
              전체 라이브러리 스캔
            </button>
            <div class="my-1 border-t border-[var(--card-border)]" />
            <button
              type="button"
              :disabled="selectedIds.length === 0"
              class="w-full px-3 py-1.5 text-left text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] disabled:opacity-40"
              @click="handleBulkDelete"
            >
              선택 항목 삭제 ({{ selectedIds.length }})
            </button>
          </div>
        </div>

        <button
          type="button"
          class="h-8 px-3 rounded-[var(--radius-sm)] border border-[var(--primary-border)] bg-[var(--card)] hover:bg-[var(--primary-subtle)] text-[var(--foreground)] font-medium inline-flex items-center gap-1"
          @click="openCreateModal"
        >
          <span>+ 라이브러리 추가</span>
        </button>
      </div>
    </div>

    <div
      v-if="feedback"
      class="p-2.5 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
      style="
        background-color: var(--info-subtle);
        border-color: var(--info-border);
        color: var(--info-foreground);
      "
    >
      {{ feedback }}
    </div>

    <!-- Kavita-style Table -->
    <div class="overflow-x-auto rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--card)]">
      <table class="w-full text-left border-collapse">
        <thead>
          <tr class="border-b border-[var(--border)] text-[var(--muted-foreground)] font-medium">
            <th class="py-3 px-4 w-32">
              <label class="inline-flex items-center gap-2 cursor-pointer select-none">
                <input
                  type="checkbox"
                  :checked="allSelected"
                  :indeterminate="someSelected"
                  class="w-4 h-4 rounded accent-[var(--primary)]"
                  @change="toggleSelectAll"
                />
                <span>모두 선택</span>
              </label>
            </th>
            <th class="py-3 px-4">이름</th>
            <th class="py-3 px-4">유형</th>
            <th class="py-3 px-4">폴더</th>
            <th class="py-3 px-4">마지막 스캔</th>
            <th class="py-3 px-4 text-right">작업</th>
          </tr>
        </thead>
        <tbody class="divide-y divide-[var(--card-border)]">
          <tr
            v-for="lib in libraryStore.libraries"
            :key="lib.id"
            class="hover:bg-[var(--card-hover)]/50 transition-colors"
          >
            <td class="py-3 px-4">
              <input
                type="checkbox"
                :checked="selectedIds.includes(lib.id)"
                :aria-label="`${lib.name} 선택`"
                class="w-4 h-4 rounded accent-[var(--primary)]"
                @change="toggleSelect(lib.id)"
              />
            </td>
            <td class="py-3 px-4">
              <button
                type="button"
                class="font-medium text-[var(--primary)] hover:underline text-left"
                @click="openEditModal(lib)"
              >
                {{ lib.name }}
              </button>
            </td>
            <td class="py-3 px-4 text-[var(--foreground)]">
              {{ formatLibraryType(lib.type) }}
            </td>
            <td
              class="py-3 px-4 tabular-nums"
              :title="getLibraryFolders(lib).join('\n') || '미지정'"
            >
              {{ getLibraryFolders(lib).length }}
            </td>
            <td class="py-3 px-4 text-[var(--muted-foreground)]">
              {{ formatRelativeTime(lib.lastScannedAt) }}
            </td>
            <td class="py-3 px-4">
              <div class="flex items-center justify-end gap-1.5">
                <button
                  type="button"
                  :disabled="scanningId !== null || bulkRunning"
                  title="라이브러리 스캔"
                  aria-label="라이브러리 스캔"
                  class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] hover:bg-[var(--card-hover)] inline-flex items-center justify-center disabled:opacity-50"
                  @click="handleScan(lib.id)"
                >
                  <AppIcon name="refresh" :size="14" :class="scanningId === lib.id ? 'animate-spin' : ''" />
                </button>
                <button
                  type="button"
                  title="라이브러리 삭제"
                  aria-label="라이브러리 삭제"
                  class="w-7 h-7 rounded-[var(--radius-sm)] bg-[#dc2626] hover:bg-[#b91c1c] text-white inline-flex items-center justify-center"
                  @click="handleDelete(lib)"
                >
                  <AppIcon name="trash" :size="14" />
                </button>
                <button
                  type="button"
                  title="라이브러리 편집"
                  aria-label="라이브러리 편집"
                  class="w-7 h-7 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] inline-flex items-center justify-center"
                  @click="openEditModal(lib)"
                >
                  <AppIcon name="edit" :size="14" />
                </button>
              </div>
            </td>
          </tr>

          <tr v-if="libraryStore.libraries.length === 0">
            <td colspan="6" class="py-8 px-4 text-center text-[var(--muted-foreground)]">
              등록된 라이브러리가 없습니다. 상단의 "+ 라이브러리 추가" 버튼으로 첫 라이브러리를 만들어 보세요.
            </td>
          </tr>
        </tbody>
        <tfoot>
          <tr class="border-t border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--muted-foreground)]">
            <td colspan="6" class="py-2.5 px-4">
              총 {{ libraryStore.libraries.length }}개
            </td>
          </tr>
        </tfoot>
      </table>
    </div>

    <LibraryFormModal
      :open="showModal"
      :editing-library="editingLibrary"
      :submitting="submitting"
      :previewing="previewing"
      :feedback="modalFeedback"
      :paused="Boolean(cleanupPreview)"
      @close="closeModal"
      @submit="handleSubmit"
      @preview-cleanup="(paths) => showCleanupPreview(paths)"
    />

    <div
      v-if="cleanupPreview"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
      @click.self="!submitting && (cleanupPreview = null)"
    >
      <div
        ref="cleanupModalRef"
        role="dialog"
        aria-modal="true"
        aria-labelledby="cleanup-preview-title"
        class="w-full max-w-xl max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] p-5 shadow-[var(--shadow-modal)] space-y-4"
      >
        <h2 id="cleanup-preview-title" class="text-[var(--text-sm)] font-semibold">원본 정리 대상</h2>
        <p class="text-[var(--muted-foreground)]">현재 감시 폴더에 있는 파일을 기준으로 표시합니다.</p>
        <p v-if="cleanupPreview.targets.length === 0">정리할 원본 파일이 없습니다.</p>
        <section v-for="group in cleanupSections" :key="group.status" class="space-y-1.5">
          <template v-if="cleanupPreview.targets.some(target => target.status === group.status)">
            <h3 class="font-semibold">{{ group.label }}</h3>
            <ul class="divide-y divide-[var(--border)] rounded-[var(--radius-sm)] border border-[var(--border)]">
              <li v-for="target in cleanupPreview.targets.filter(item => item.status === group.status)" :key="target.sourcePath" class="p-2.5">
                <div class="font-medium break-all">{{ target.fileName }}</div>
                <div class="break-all text-[var(--muted-foreground)]">{{ target.sourcePath }}</div>
              </li>
            </ul>
          </template>
        </section>
        <div class="flex justify-end gap-2 border-t border-[var(--border)] pt-3">
          <button type="button" :disabled="submitting" class="rounded-[var(--radius-sm)] border border-[var(--border)] px-3 py-1.5" @click="cleanupPreview = null">
            {{ cleanupPreview.pendingSave ? '돌아가기' : '닫기' }}
          </button>
          <button
            v-if="cleanupPreview.pendingSave"
            type="button"
            :disabled="submitting"
            class="rounded-[var(--radius-sm)] bg-[var(--primary)] px-3 py-1.5 font-semibold text-[var(--primary-foreground)] disabled:opacity-50"
            @click="confirmCleanupSettings"
          >
            {{ submitting ? '저장 중…' : '이 설정으로 저장' }}
          </button>
        </div>
      </div>
    </div>

    <div
      v-if="scanReports.length > 0"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
      @click.self="scanReports = []"
    >
      <div
        ref="scanReportModalRef"
        role="dialog"
        aria-modal="true"
        aria-labelledby="scan-report-title"
        class="w-full max-w-2xl max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] p-5 shadow-[var(--shadow-modal)] space-y-4"
      >
        <h2 id="scan-report-title" class="text-[var(--text-sm)] font-semibold">서재 스캔 결과</h2>
        <section v-for="entry in scanReports" :key="entry.id" class="space-y-3 rounded-[var(--radius-sm)] border border-[var(--border)] p-3">
          <h3 class="font-semibold">{{ entry.name }}</h3>
          <p v-if="entry.error" role="alert" class="text-[var(--danger)]">{{ entry.error }}</p>
          <template v-if="entry.report">
            <p class="text-[var(--muted-foreground)]">
              새 작품 {{ entry.report.newSeriesCount }}개 · 새 회차 {{ entry.report.registered.length }}개 · 중복 {{ entry.report.duplicates.length }}개 · 실패 {{ entry.report.failures.length }}개
            </p>
            <ul v-if="entry.report.registered.length > 0" class="divide-y divide-[var(--border)]">
              <li v-for="item in entry.report.registered" :key="item.chapterId" class="py-2">
                <div class="font-medium break-all">
                  {{ item.seriesTitle }} · {{ item.chapterTitle }}
                  <span v-if="item.newSeries" class="ml-1 text-[var(--link)]">새 작품</span>
                </div>
                <div class="break-all text-[var(--muted-foreground)]">{{ item.sourcePath }}</div>
              </li>
            </ul>
            <details v-if="entry.report.duplicates.length > 0" open>
              <summary class="cursor-pointer font-medium">중복으로 건너뛴 파일</summary>
              <ul class="space-y-1 pl-4 pt-1 text-[var(--muted-foreground)]">
                <li v-for="item in entry.report.duplicates" :key="item.sourcePath" class="break-all">{{ item.sourcePath }}</li>
              </ul>
            </details>
            <details v-if="entry.report.failures.length > 0" open>
              <summary class="cursor-pointer font-medium text-[var(--danger)]">실패한 항목</summary>
              <ul class="space-y-1 pl-4 pt-1">
                <li v-for="item in entry.report.failures" :key="item.sourcePath" class="break-all">
                  <div>{{ item.sourcePath }}</div>
                  <div class="text-[var(--muted-foreground)]">{{ item.reason }}</div>
                </li>
              </ul>
            </details>
          </template>
        </section>
        <div class="flex justify-end border-t border-[var(--border)] pt-3">
          <button type="button" class="rounded-[var(--radius-sm)] border border-[var(--border)] px-3 py-1.5" @click="scanReports = []">닫기</button>
        </div>
      </div>
    </div>

    <!-- Library Delete Confirmation Modal -->
    <div
      v-if="deleteTargetIds"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
      @click.self="!deletingLibraries && (deleteTargetIds = null)"
    >
      <div
        ref="deleteModalRef"
        role="dialog"
        aria-modal="true"
        aria-label="라이브러리 삭제 확인"
        class="w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
      >
        <div class="font-semibold text-[var(--text-sm)]">{{ deleteConfirmTitle }}</div>

        <label class="flex items-start gap-2 cursor-pointer p-2.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)]">
          <input
            v-model="deleteRemoteFiles"
            type="checkbox"
            class="mt-0.5 accent-[#dc2626]"
          />
          <span>
            <span class="block font-medium text-[var(--foreground)]">Google Drive에 백업된 암호화 파일도 함께 삭제</span>
            <span class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              체크 해제 시 원격 Drive 백업 파일은 보존됩니다.
            </span>
          </span>
        </label>

        <div class="flex justify-end gap-2">
          <button
            type="button"
            :disabled="deletingLibraries"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)]"
            @click="deleteTargetIds = null"
          >
            취소
          </button>
          <button
            type="button"
            :disabled="deletingLibraries"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] bg-[#dc2626] hover:bg-[#b91c1c] text-white font-semibold disabled:opacity-50"
            @click="confirmDeleteLibraries"
          >
            {{ deletingLibraries ? '삭제 중...' : '삭제' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
