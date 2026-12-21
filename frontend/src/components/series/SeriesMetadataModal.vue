<script setup lang="ts">
import { t } from '@/i18n'
import { AGE_RATING_OPTIONS, formatAccessRating } from '@/utils/formatters'
import { reactive, ref, useId, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import { getCoverImageUrl, type SeriesUpdatePayload } from '@/api/library'
import type { AgeRating, PublicationStatus, Series } from '@/types/models'

const props = withDefaults(
  defineProps<{
    open: boolean
    series: Series | null
    saving?: boolean
    uploadingCover?: boolean
    coverError?: string | null
  }>(),
  {
    saving: false,
    uploadingCover: false,
    coverError: null,
  },
)

const emit = defineEmits<{
  close: []
  save: [payload: SeriesUpdatePayload]
  uploadCover: [file: File]
}>()

const dialogRef = ref<HTMLElement | null>(null)
const coverInputRef = ref<HTMLInputElement | null>(null)
const titleId = useId()

const form = reactive<{
  title: string
  titleLocked: boolean
  coverLocked: boolean
  sortTitle: string
  localizedTitle: string
  author: string
  artist: string
  publisher: string
  publicationStatus: PublicationStatus
  ageRating: AgeRating
  tagsText: string
  summary: string
}>({
  title: '',
  titleLocked: false,
  coverLocked: false,
  sortTitle: '',
  localizedTitle: '',
  author: '',
  artist: '',
  publisher: '',
  publicationStatus: 'ONGOING',
  ageRating: 'EVERYONE',
  tagsText: '',
  summary: '',
})

function syncFromSeries(): void {
  if (!props.series) return
  form.title = props.series.title
  form.titleLocked = props.series.titleLocked
  form.coverLocked = props.series.coverLocked
  form.sortTitle = props.series.sortTitle || ''
  form.localizedTitle = props.series.localizedTitle || ''
  form.author = props.series.author || ''
  form.artist = props.series.artist || ''
  form.publisher = props.series.publisher || ''
  form.publicationStatus = props.series.publicationStatus
  form.ageRating = props.series.ageRating
  form.tagsText = (props.series.tags ?? []).join(', ')
  form.summary = props.series.summary || ''
}

watch(
  () => [props.open, props.series] as const,
  ([isOpen]) => {
    if (isOpen) {
      syncFromSeries()
    }
  },
  { immediate: true },
)

function handleClose(): void {
  if (props.saving || props.uploadingCover) return
  emit('close')
}

function triggerCoverFilePicker(): void {
  if (props.uploadingCover) return
  coverInputRef.value?.click()
}

function handleCoverFileChange(event: Event): void {
  const input = event.target as HTMLInputElement | null
  const file = input?.files?.[0]
  if (file) {
    emit('uploadCover', file)
  }
  if (input) {
    input.value = ''
  }
}

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: handleClose,
})

function handleSubmit(): void {
  if (!form.title.trim()) return
  const tags = form.tagsText
    .split(',')
    .map((t) => t.trim())
    .filter(Boolean)
  emit('save', {
    title: form.title.trim(),
    titleLocked: form.titleLocked,
    coverLocked: form.coverLocked,
    sortTitle: form.sortTitle.trim() || null,
    localizedTitle: form.localizedTitle.trim() || null,
    author: form.author.trim() || null,
    artist: form.artist.trim() || null,
    publisher: form.publisher.trim() || null,
    publicationStatus: form.publicationStatus,
    ageRating: form.ageRating,
    tags,
    summary: form.summary.trim() || null,
  })
}
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open && series"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center p-4 text-[var(--text-xs)]"
    >
      <div
        class="absolute inset-0 bg-[var(--overlay-backdrop)]"
        aria-hidden="true"
        @click="handleClose"
      />

      <div
        ref="dialogRef"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="titleId"
        class="relative w-full max-w-lg max-h-[90vh] overflow-y-auto rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--foreground)]"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 :id="titleId" class="text-[var(--text-sm)] font-semibold">{{ t('seriesMetadata.editTitleInformation') }}</h3>
          <button
            type="button"
            :disabled="saving"
            :aria-label="t('common.close')"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] disabled:opacity-50"
            @click="handleClose"
          >
            ✕
          </button>
        </div>

        <form class="space-y-3" @submit.prevent="handleSubmit">
          <div class="space-y-1">
            <label for="series-edit-title" class="block text-[var(--muted-foreground)]">{{ t('common.title') }}</label>
            <input
              id="series-edit-title"
              v-model="form.title"
              type="text"
              required
              :disabled="series.titleLocked && form.titleLocked"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] disabled:opacity-60"
            />
          </div>

          <div class="flex flex-wrap gap-4">
            <label class="inline-flex items-center gap-1.5">
              <input v-model="form.titleLocked" type="checkbox" />
              {{ t('seriesMetadata.lockTitle') }}
            </label>
            <label class="inline-flex items-center gap-1.5" :title="t('seriesMetadata.keepTheSeriesCoverWhenChapterCoversChange')">
              <input v-model="form.coverLocked" type="checkbox" />
              {{ t('seriesMetadata.lockSeriesCover') }}
            </label>
          </div>

          <div class="flex items-center gap-3 p-2.5 rounded-[var(--radius-sm)] border border-[var(--card-border)] bg-[var(--background)]">
            <div class="w-12 h-[72px] shrink-0 rounded-[var(--radius-sm)] overflow-hidden bg-[var(--bg-subtle)] border border-[var(--card-border)] flex items-center justify-center text-[var(--text-2xs)] text-[var(--muted-foreground)]">
              <img
                v-if="getCoverImageUrl(series.coverPath, series.updatedAt)"
                :src="getCoverImageUrl(series.coverPath, series.updatedAt)!"
                :alt="series.title"
                class="w-full h-full object-cover"
              />
              <span v-else>{{ t('common.cover') }}</span>
            </div>
            <div class="min-w-0 flex-1 space-y-1">
              <div class="text-[var(--muted-foreground)]">{{ t('seriesMetadata.seriesCoverImage') }}</div>
              <div class="flex flex-wrap items-center gap-2">
                <input
                  ref="coverInputRef"
                  type="file"
                  accept="image/*"
                  class="hidden"
                  @change="handleCoverFileChange"
                />
                <button
                  type="button"
                  :disabled="uploadingCover || saving"
                  class="px-3 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] font-medium disabled:opacity-50"
                  @click="triggerCoverFilePicker"
                >
                  {{ uploadingCover ? t('seriesMetadata.uploadingCover') : t('seriesMetadata.uploadCover') }}
                </button>
                <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
                  {{ t('seriesMetadata.coverUploadHint') }}
                </span>
              </div>
              <p v-if="coverError" class="text-[var(--text-2xs)] text-[var(--danger-foreground)]">
                {{ coverError }}
              </p>
            </div>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <div class="space-y-1">
              <label for="series-edit-sort-title" class="block text-[var(--muted-foreground)]">{{ t('seriesMetadata.sortTitle') }}</label>
              <input
                id="series-edit-sort-title"
                v-model="form.sortTitle"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
            <div class="space-y-1">
              <label for="series-edit-localized-title" class="block text-[var(--muted-foreground)]">{{ t('seriesMetadata.localizedTitle') }}</label>
              <input
                id="series-edit-localized-title"
                v-model="form.localizedTitle"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <div class="space-y-1">
              <label for="series-edit-author" class="block text-[var(--muted-foreground)]">{{ t('common.author') }}</label>
              <input
                id="series-edit-author"
                v-model="form.author"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
            <div class="space-y-1">
              <label for="series-edit-artist" class="block text-[var(--muted-foreground)]">{{ t('seriesMetadata.artist') }}</label>
              <input
                id="series-edit-artist"
                v-model="form.artist"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
            <div class="space-y-1">
              <label for="series-edit-publisher" class="block text-[var(--muted-foreground)]">{{ t('common.publisher') }}</label>
              <input
                id="series-edit-publisher"
                v-model="form.publisher"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label for="series-edit-status" class="block text-[var(--muted-foreground)]">{{ t('common.publicationStatus') }}</label>
              <select
                id="series-edit-status"
                v-model="form.publicationStatus"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="ONGOING">{{ t('metadata.ongoing') }}</option>
                <option value="COMPLETED">{{ t('metadata.completed') }}</option>
                <option value="HIATUS">{{ t('metadata.hiatus') }}</option>
              </select>
            </div>
            <div class="space-y-1">
              <label for="series-edit-age-rating" class="block text-[var(--muted-foreground)]">{{ t('common.ageRating') }}</label>
              <select
                id="series-edit-age-rating"
                v-model="form.ageRating"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option v-for="option in AGE_RATING_OPTIONS" :key="option.value" :value="option.value">
                  {{ formatAccessRating(option.value) }}
                </option>
              </select>
            </div>
          </div>

          <div class="space-y-1">
            <label for="series-edit-tags" class="block text-[var(--muted-foreground)]">{{ t('seriesMetadata.tagsCommaSeparated') }}</label>
            <input
              id="series-edit-tags"
              v-model="form.tagsText"
              type="text"
              :placeholder="t('seriesMetadata.eGActionFantasyCompleted')"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="space-y-1">
            <label for="series-edit-summary" class="block text-[var(--muted-foreground)]">{{ t('series.synopsis') }}</label>
            <textarea
              id="series-edit-summary"
              v-model="form.summary"
              rows="3"
              class="w-full p-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="flex justify-end gap-2 pt-2 border-t border-[var(--card-border)]">
            <button
              type="button"
              :disabled="saving"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] disabled:opacity-50"
              @click="handleClose"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="submit"
              :disabled="saving"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
            >
              {{ saving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </Teleport>
</template>
