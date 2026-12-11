<script setup lang="ts">
import { t } from '@/i18n'
import { computed, ref, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import { PUBLICATION_STATUS_OPTIONS } from '@/utils/formatters'
import type { PublicationStatus } from '@/types/models'

export interface LibraryBulkEditSubmitPayload {
  author?: string
  publicationStatus?: PublicationStatus
  addTags: string[]
  removeTags: string[]
}

const props = defineProps<{
  open: boolean
  targetCount: number
  saving: boolean
  error: string | null
}>()

const emit = defineEmits<{
  close: []
  submit: [payload: LibraryBulkEditSubmitPayload]
}>()

const modalRef = ref<HTMLElement | null>(null)
const authorEnabled = ref(false)
const author = ref('')
const publicationStatus = ref<PublicationStatus | ''>('')
const addTags = ref('')
const removeTags = ref('')

function splitTags(value: string): string[] {
  return value.split(',').map((tag) => tag.trim()).filter(Boolean)
}

const canSave = computed(
  () =>
    authorEnabled.value ||
    publicationStatus.value !== '' ||
    splitTags(addTags.value).length > 0 ||
    splitTags(removeTags.value).length > 0,
)

function resetForm(): void {
  authorEnabled.value = false
  author.value = ''
  publicationStatus.value = ''
  addTags.value = ''
  removeTags.value = ''
}

function handleClose(): void {
  if (!props.saving) {
    emit('close')
  }
}

function handleSubmit(): void {
  if (!canSave.value || props.saving) return
  emit('submit', {
    author: authorEnabled.value ? author.value.trim() : undefined,
    publicationStatus: publicationStatus.value || undefined,
    addTags: splitTags(addTags.value),
    removeTags: splitTags(removeTags.value),
  })
}

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      resetForm()
    }
  },
)

useModalFocusTrap({
  containerRef: modalRef,
  isOpen: () => props.open,
  onEscape: handleClose,
})
</script>

<template>
  <div
    v-if="open"
    class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center bg-[var(--overlay-backdrop)] p-4"
    @click.self="handleClose"
  >
    <form
      ref="modalRef"
      role="dialog"
      aria-modal="true"
      aria-labelledby="bulk-series-title"
      class="w-full max-w-md max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] border border-[var(--border)] bg-[var(--card)] p-5 text-[var(--text-xs)] shadow-[var(--shadow-modal)] space-y-4"
      @submit.prevent="handleSubmit"
    >
      <h2 id="bulk-series-title" class="text-[var(--text-sm)] font-semibold">
        {{ t('bulkEdit.selectedTitles', { targetCount }, targetCount) }}
      </h2>
      <div class="space-y-1.5">
        <label class="flex items-center gap-2">
          <input id="bulk-series-author-toggle" v-model="authorEnabled" type="checkbox" />
          {{ t('bulkEdit.changeAuthor') }}
        </label>
        <input
          v-model="author"
          :aria-label="t('bulkEdit.authorName')"
          :disabled="!authorEnabled"
          :placeholder="t('bulkEdit.leaveBlankToClearTheCurrentAuthor')"
          class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5 disabled:opacity-50"
        />
      </div>
      <label class="block space-y-1.5">
        <span>{{ t('common.publicationStatus') }}</span>
        <select
          v-model="publicationStatus"
          class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5"
        >
          <option value="">{{ t('bulkEdit.noChange') }}</option>
          <option v-for="option in PUBLICATION_STATUS_OPTIONS" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>
      </label>
      <label class="block space-y-1.5">
        <span>{{ t('bulkEdit.tagsToAdd') }}</span>
        <input
          v-model="addTags"
          :placeholder="t('bulkEdit.separateWithCommas')"
          class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5"
        />
      </label>
      <label class="block space-y-1.5">
        <span>{{ t('bulkEdit.tagsToRemove') }}</span>
        <input
          v-model="removeTags"
          :placeholder="t('bulkEdit.separateWithCommas')"
          class="w-full h-9 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] px-2.5"
        />
      </label>
      <p v-if="error" role="alert" class="text-[var(--danger)]">{{ error }}</p>
      <div class="flex justify-end gap-2 border-t border-[var(--border)] pt-3">
        <button
          type="button"
          :disabled="saving"
          class="rounded-[var(--radius-sm)] border border-[var(--border)] px-3 py-1.5"
          @click="handleClose"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="submit"
          :disabled="!canSave || saving"
          class="rounded-[var(--radius-sm)] bg-[var(--primary)] px-3 py-1.5 font-semibold text-[var(--primary-foreground)] disabled:opacity-50"
        >
          {{ saving ? t('common.savingEllipsis') : t('common.save') }}
        </button>
      </div>
    </form>
  </div>
</template>
