<script setup lang="ts">
import { t } from '@/i18n'
import { ref, useId, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type { CollectionItem } from '@/api/library'

const props = defineProps<{
  open: boolean
  seriesId: number
  collections: CollectionItem[]
}>()

const emit = defineEmits<{
  close: []
  toggle: [collection: CollectionItem]
  create: [name: string]
}>()

const dialogRef = ref<HTMLElement | null>(null)
const titleId = useId()
const newCollectionName = ref('')

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      newCollectionName.value = ''
    }
  },
)

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

function isInCollection(col: CollectionItem): boolean {
  return col.series.some((s) => s.id === props.seriesId)
}

function handleCreate(): void {
  const name = newCollectionName.value.trim()
  if (!name) return
  emit('create', name)
  newCollectionName.value = ''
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
        @click="emit('close')"
      />

      <div
        ref="dialogRef"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="titleId"
        class="relative w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--foreground)]"
      >
        <div class="flex items-center justify-between border-b border-[var(--card-border)] pb-3">
          <h3 :id="titleId" class="text-[var(--text-sm)] font-semibold">{{ t('seriesCollections.manageCollections') }}</h3>
          <button
            type="button"
            :aria-label="t('common.close')"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)]"
            @click="emit('close')"
          >
            ✕
          </button>
        </div>

        <div class="space-y-2 max-h-56 overflow-y-auto">
          <label
            v-for="col in collections"
            :key="col.id"
            class="flex items-center justify-between p-2 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] cursor-pointer"
          >
            <span class="flex items-center gap-2">
              <input
                type="checkbox"
                :checked="isInCollection(col)"
                class="accent-[var(--primary)]"
                @change="emit('toggle', col)"
              />
              <span>{{ col.name }}</span>
            </span>
            <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ col.seriesCount }}</span>
          </label>
          <p v-if="collections.length === 0" class="text-[var(--muted-foreground)] text-center py-2">
            {{ t('seriesCollections.noCollectionsYet') }}
          </p>
        </div>

        <form class="flex items-center gap-2 pt-2 border-t border-[var(--card-border)]" @submit.prevent="handleCreate">
          <input
            v-model="newCollectionName"
            type="text"
            :aria-label="t('collections.newCollectionName')"
            :placeholder="t('collections.newCollectionNameEllipsis')"
            class="flex-1 h-8 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
          />
          <button
            type="submit"
            :disabled="!newCollectionName.trim()"
            class="h-8 px-3 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-medium disabled:opacity-50"
          >
            {{ t('common.add') }}
          </button>
        </form>
      </div>
    </div>
  </Teleport>
</template>
