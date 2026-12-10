<script setup lang="ts">
import { ref, useId, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type { ReadingListSummary } from '@/api/library'

const props = withDefaults(
  defineProps<{
    open: boolean
    targetLabel: string
    readingLists: ReadingListSummary[]
    loading?: boolean
    saving?: boolean
  }>(),
  {
    loading: false,
    saving: false,
  },
)

const emit = defineEmits<{
  close: []
  select: [list: ReadingListSummary]
  create: [name: string]
}>()

const dialogRef = ref<HTMLElement | null>(null)
const titleId = useId()
const newReadingListName = ref('')

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      newReadingListName.value = ''
    }
  },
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

function handleCreate(): void {
  const name = newReadingListName.value.trim()
  if (!name || props.saving) return
  emit('create', name)
  newReadingListName.value = ''
}
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open"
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
        class="relative w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--foreground)]"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <div class="min-w-0">
            <h3 :id="titleId" class="text-[var(--text-sm)] font-semibold">리딩 리스트에 추가</h3>
            <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] truncate mt-0.5">
              {{ targetLabel }}
            </p>
          </div>
          <button
            type="button"
            :disabled="saving"
            aria-label="닫기"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] shrink-0 disabled:opacity-50"
            @click="handleClose"
          >
            ✕
          </button>
        </div>

        <div class="space-y-1.5 max-h-56 overflow-y-auto">
          <p v-if="loading" class="text-[var(--muted-foreground)] text-center py-3">
            리딩 리스트를 불러오는 중...
          </p>
          <template v-else>
            <button
              v-for="list in readingLists"
              :key="list.id"
              type="button"
              :disabled="saving"
              class="w-full flex items-center justify-between gap-2 p-2 rounded-[var(--radius-sm)] border border-transparent hover:border-[var(--border)] hover:bg-[var(--card-hover)] text-left transition-colors disabled:opacity-50"
              @click="emit('select', list)"
            >
              <span class="truncate font-medium text-[var(--foreground)]">{{ list.name }}</span>
              <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)] tabular-nums shrink-0">
                {{ list.itemCount }}화
              </span>
            </button>
            <p v-if="readingLists.length === 0" class="text-[var(--muted-foreground)] text-center py-2">
              아직 리딩 리스트가 없습니다.
            </p>
          </template>
        </div>

        <form class="flex items-center gap-2 pt-2 border-t border-[var(--card-border)]" @submit.prevent="handleCreate">
          <input
            v-model="newReadingListName"
            type="text"
            aria-label="새 리딩 리스트 이름"
            placeholder="새 리딩 리스트 이름..."
            class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
          />
          <button
            type="submit"
            :disabled="saving || !newReadingListName.trim()"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
          >
            추가
          </button>
        </form>
      </div>
    </div>
  </Teleport>
</template>
