<script setup lang="ts">
import { reactive, ref, useId, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type { SeriesUpdatePayload } from '@/api/library'
import type { AgeRating, PublicationStatus, Series } from '@/types/models'

const props = withDefaults(
  defineProps<{
    open: boolean
    series: Series | null
    saving?: boolean
  }>(),
  {
    saving: false,
  },
)

const emit = defineEmits<{
  close: []
  save: [payload: SeriesUpdatePayload]
}>()

const dialogRef = ref<HTMLElement | null>(null)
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
  if (props.saving) return
  emit('close')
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
          <h3 :id="titleId" class="text-[var(--text-sm)] font-semibold">작품 정보 편집</h3>
          <button
            type="button"
            :disabled="saving"
            aria-label="닫기"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] disabled:opacity-50"
            @click="handleClose"
          >
            ✕
          </button>
        </div>

        <form class="space-y-3" @submit.prevent="handleSubmit">
          <div class="space-y-1">
            <label for="series-edit-title" class="block text-[var(--muted-foreground)]">제목</label>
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
              제목 잠금
            </label>
            <label class="inline-flex items-center gap-1.5" title="회차 표지를 바꿔도 작품 표지를 유지합니다">
              <input v-model="form.coverLocked" type="checkbox" />
              작품 표지 잠금
            </label>
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1">
              <label for="series-edit-author" class="block text-[var(--muted-foreground)]">작가</label>
              <input
                id="series-edit-author"
                v-model="form.author"
                type="text"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              />
            </div>
            <div class="space-y-1">
              <label for="series-edit-publisher" class="block text-[var(--muted-foreground)]">출판사</label>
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
              <label for="series-edit-status" class="block text-[var(--muted-foreground)]">연재 상태</label>
              <select
                id="series-edit-status"
                v-model="form.publicationStatus"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="ONGOING">연재중</option>
                <option value="COMPLETED">완결</option>
                <option value="HIATUS">휴재</option>
              </select>
            </div>
            <div class="space-y-1">
              <label for="series-edit-age-rating" class="block text-[var(--muted-foreground)]">연령 등급</label>
              <select
                id="series-edit-age-rating"
                v-model="form.ageRating"
                class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
              >
                <option value="EVERYONE">EVERYONE</option>
                <option value="TEEN">TEEN (12+)</option>
                <option value="MATURE">MATURE (15+)</option>
                <option value="ADULT">ADULT (19+)</option>
              </select>
            </div>
          </div>

          <div class="space-y-1">
            <label for="series-edit-tags" class="block text-[var(--muted-foreground)]">태그 (쉼표로 구분)</label>
            <input
              id="series-edit-tags"
              v-model="form.tagsText"
              type="text"
              placeholder="예: 액션, 판타지, 완결추천"
              class="w-full h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
            />
          </div>

          <div class="space-y-1">
            <label for="series-edit-summary" class="block text-[var(--muted-foreground)]">줄거리</label>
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
              취소
            </button>
            <button
              type="submit"
              :disabled="saving"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
            >
              {{ saving ? '저장 중...' : '저장' }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </Teleport>
</template>
