<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import DirectoryPickerModal from '@/components/settings/DirectoryPickerModal.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type {
  GroupingMode,
  Library,
  LibraryType,
  LibraryUpsertPayload,
  PageSize,
  ReadDirection,
} from '@/types/models'

const props = withDefaults(
  defineProps<{
    open: boolean
    editingLibrary: Library | null
    submitting: boolean
    previewing: boolean
    feedback: string | null
    paused?: boolean
  }>(),
  {
    paused: false,
  },
)

const emit = defineEmits<{
  close: []
  submit: [payload: LibraryUpsertPayload]
  'preview-cleanup': [watchPaths: string[]]
}>()

const libraryModalRef = ref<HTMLElement | null>(null)
const showDirectoryPicker = ref(false)
const pickingFolderIndex = ref<number | null>(null)

const form = reactive<{
  name: string
  type: LibraryType
  groupingMode: GroupingMode
  useCloudStorage: boolean
  watchPaths: string[]
  deleteSourceAfterIngest: boolean
  defaultReadDirection: ReadDirection
  defaultPageSize: PageSize
  defaultFirstPageSingle: boolean
}>({
  name: '',
  type: 'MANGA',
  groupingMode: 'AUTO_SERIES',
  useCloudStorage: false,
  watchPaths: ['/data/test'],
  deleteSourceAfterIngest: true,
  defaultReadDirection: 'RTL',
  defaultPageSize: 2,
  defaultFirstPageSingle: true,
})

function getLibraryFolders(lib: Library): string[] {
  if (lib.watchPaths && lib.watchPaths.length > 0) {
    return lib.watchPaths
  }
  return lib.watchPath ? [lib.watchPath] : []
}

function initializeForm(): void {
  const lib = props.editingLibrary
  if (lib) {
    form.name = lib.name
    form.type = lib.type
    form.groupingMode = lib.groupingMode
    form.useCloudStorage = lib.defaultStorageType === 'GDRIVE_ENC'
    const existingFolders = getLibraryFolders(lib)
    form.watchPaths = existingFolders.length > 0 ? [...existingFolders] : ['']
    form.deleteSourceAfterIngest = lib.deleteSourceAfterIngest
    form.defaultReadDirection = lib.type === 'WEBTOON' ? 'TB' : 'RTL'
    form.defaultPageSize = lib.type === 'WEBTOON' ? 1 : 2
    form.defaultFirstPageSingle = true
  } else {
    form.name = ''
    form.type = 'MANGA'
    form.groupingMode = 'AUTO_SERIES'
    form.useCloudStorage = false
    form.watchPaths = ['/data/test']
    form.deleteSourceAfterIngest = true
    form.defaultReadDirection = 'RTL'
    form.defaultPageSize = 2
    form.defaultFirstPageSingle = true
  }
}

watch(
  () => [props.open, props.editingLibrary] as const,
  ([isOpen]) => {
    if (isOpen) {
      initializeForm()
    } else {
      showDirectoryPicker.value = false
      pickingFolderIndex.value = null
    }
  },
)

function handleClose(): void {
  if (props.submitting || props.previewing) return
  emit('close')
}

function addFolderSlot(): void {
  form.watchPaths.push('')
}

function removeFolderSlot(index: number): void {
  form.watchPaths.splice(index, 1)
  if (form.watchPaths.length === 0) {
    form.watchPaths.push('')
  }
}

function openDirectoryPickerFor(index: number): void {
  pickingFolderIndex.value = index
  showDirectoryPicker.value = true
}

function handleDirectorySelected(path: string): void {
  if (pickingFolderIndex.value !== null && pickingFolderIndex.value < form.watchPaths.length) {
    form.watchPaths[pickingFolderIndex.value] = path
  } else {
    form.watchPaths.push(path)
  }
  pickingFolderIndex.value = null
}

function getNormalizedWatchPaths(): string[] {
  return Array.from(new Set(form.watchPaths.map((p) => p.trim()).filter(Boolean)))
}

function handleSubmit(): void {
  if (!form.name.trim() || props.submitting || props.previewing) return
  const normalizedPaths = getNormalizedWatchPaths()
  emit('submit', {
    name: form.name.trim(),
    type: form.type,
    groupingMode: form.groupingMode,
    defaultStorageType: (form.useCloudStorage ? 'GDRIVE_ENC' : 'LOCAL') as 'GDRIVE_ENC' | 'LOCAL',
    watchPath: normalizedPaths[0] ?? null,
    watchPaths: normalizedPaths,
    deleteSourceAfterIngest: form.deleteSourceAfterIngest,
    defaultReadDirection: form.defaultReadDirection,
    defaultPageSize: form.defaultReadDirection === 'TB' ? (1 as PageSize) : form.defaultPageSize,
    defaultFirstPageSingle: form.defaultFirstPageSingle,
  })
}

useModalFocusTrap({
  containerRef: libraryModalRef,
  isOpen: () => props.open,
  paused: () => showDirectoryPicker.value || props.paused,
  onEscape: handleClose,
})
</script>

<template>
  <div
    v-if="open"
    class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
    @click.self="handleClose"
  >
    <div
      ref="libraryModalRef"
      role="dialog"
      aria-modal="true"
      :aria-label="editingLibrary !== null ? '라이브러리 편집' : '새 라이브러리 추가'"
      class="w-full max-w-2xl max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4"
    >
      <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
        <h3 class="text-[var(--text-sm)] font-semibold">
          {{ editingLibrary !== null ? '라이브러리 편집' : '새 라이브러리 추가' }}
        </h3>
        <button
          type="button"
          aria-label="닫기"
          class="w-7 h-7 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] flex items-center justify-center text-[var(--muted-foreground)]"
          @click="handleClose"
        >
          <AppIcon name="close" :size="14" />
        </button>
      </div>

      <form class="space-y-4" @submit.prevent="handleSubmit">
        <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <div class="space-y-1">
            <label for="library-modal-name" class="block text-[var(--muted-foreground)]">라이브러리 이름</label>
            <input
              id="library-modal-name"
              v-model="form.name"
              type="text"
              required
              placeholder="일본 만화"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="space-y-1">
            <label for="library-modal-type" class="block text-[var(--muted-foreground)]">유형</label>
            <select
              id="library-modal-type"
              v-model="form.type"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            >
              <option value="MANGA">만화 (MANGA)</option>
              <option value="COMIC">코믹스 (COMIC)</option>
              <option value="WEBTOON">웹툰 (WEBTOON)</option>
            </select>
          </div>

          <div class="space-y-1">
            <label for="library-modal-grouping" class="block text-[var(--muted-foreground)]">분류 방식</label>
            <select
              id="library-modal-grouping"
              v-model="form.groupingMode"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            >
              <option value="AUTO_SERIES">AUTO_SERIES (자동 시리즈)</option>
              <option value="MANUAL_FLAT">MANUAL_FLAT (낱권 수동 묶기)</option>
            </select>
          </div>
        </div>

        <!-- Multi-folder Watch Paths -->
        <div class="space-y-2 pt-2 border-t border-[var(--card-border)]">
          <div class="flex items-center justify-between">
            <label for="library-watch-path-0" class="font-medium text-[var(--foreground)]">폴더 (Watch 경로)</label>
            <button
              type="button"
              class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium"
              @click="addFolderSlot"
            >
              + 폴더 추가
            </button>
          </div>

          <div class="space-y-2">
            <div
              v-for="(_, index) in form.watchPaths"
              :key="index"
              class="flex items-center gap-2"
            >
              <input
                :id="`library-watch-path-${index}`"
                v-model="form.watchPaths[index]"
                type="text"
                :aria-label="`Watch 경로 ${index + 1}`"
                placeholder="/data/test"
                class="flex-1 min-w-0 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] font-mono-code"
              />
              <button
                type="button"
                class="h-8 px-3 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] hover:bg-[var(--card-hover)] font-medium shrink-0"
                @click="openDirectoryPickerFor(index)"
              >
                폴더 선택
              </button>
              <button
                type="button"
                title="폴더 제거"
                aria-label="폴더 제거"
                class="h-8 w-8 rounded-[var(--radius-sm)] border border-[var(--danger-border)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)] inline-flex items-center justify-center shrink-0"
                @click="removeFolderSlot(index)"
              >
                <AppIcon name="close" :size="14" />
              </button>
            </div>
          </div>

          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            하나의 라이브러리에 여러 폴더를 연결할 수 있습니다. (비워두면 자동 감시 안 함)
          </p>
        </div>

        <!-- Storage & Reader Settings -->
        <div class="space-y-3 pt-2 border-t border-[var(--card-border)]">
          <label class="inline-flex items-start gap-2 cursor-pointer">
            <input
              v-model="form.useCloudStorage"
              type="checkbox"
              class="mt-0.5 accent-[var(--primary)]"
            />
            <span>
              <span class="block font-medium">클라우드(Google Drive) 암호화 연동</span>
              <span class="block text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                해제 시 기본 로컬 스토리지(LOCAL)에 저장됩니다.
              </span>
            </span>
          </label>

          <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div class="space-y-1">
              <label for="library-modal-direction" class="block text-[var(--muted-foreground)]">1차 기본 읽기 방향</label>
              <select
                id="library-modal-direction"
                v-model="form.defaultReadDirection"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="RTL">우→좌 (RTL)</option>
                <option value="LTR">좌→우 (LTR)</option>
                <option value="TB">웹툰 세로 스크롤 (TB)</option>
              </select>
            </div>
            <div class="space-y-1">
              <label for="library-modal-pagesize" class="block text-[var(--muted-foreground)]">1차 기본 페이지 분할</label>
              <select
                id="library-modal-pagesize"
                v-model.number="form.defaultPageSize"
                :disabled="form.defaultReadDirection === 'TB'"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] disabled:opacity-50"
              >
                <option :value="1">1P (단면)</option>
                <option :value="2">2P (양면)</option>
              </select>
            </div>
            <div class="flex items-end pb-1">
              <label class="inline-flex items-center gap-2 cursor-pointer">
                <input
                  v-model="form.deleteSourceAfterIngest"
                  type="checkbox"
                  class="accent-[var(--primary)]"
                />
                <span>인제스트 완료 후 원본 삭제</span>
              </label>
            </div>
          </div>
        </div>

        <p v-if="feedback" role="alert" class="text-[var(--danger)]">{{ feedback }}</p>
        <div class="flex flex-wrap justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
          <button
            type="button"
            :disabled="previewing || submitting"
            class="mr-auto rounded-[var(--radius-sm)] border border-[var(--border)] px-3 py-1.5 disabled:opacity-50"
            @click="emit('preview-cleanup', getNormalizedWatchPaths())"
          >
            {{ previewing ? '대상 확인 중…' : '정리 대상 미리보기' }}
          </button>
          <button
            type="button"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
            @click="handleClose"
          >
            취소
          </button>
          <button
            type="submit"
            :disabled="submitting || previewing"
            class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
          >
            {{ submitting ? '저장 중...' : '저장' }}
          </button>
        </div>
      </form>
    </div>
  </div>

  <DirectoryPickerModal
    :open="showDirectoryPicker"
    :initial-path="pickingFolderIndex !== null ? form.watchPaths[pickingFolderIndex] : ''"
    @close="showDirectoryPicker = false"
    @select="handleDirectorySelected"
  />
</template>
