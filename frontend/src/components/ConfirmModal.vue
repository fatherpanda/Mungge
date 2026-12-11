<script setup lang="ts">
import { t } from '@/i18n'
import { ref, useId } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'

const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    message?: string
    confirmLabel?: string
    cancelLabel?: string
    danger?: boolean
    loading?: boolean
  }>(),
  {
    message: '',
    danger: false,
    loading: false,
  },
)

const emit = defineEmits<{
  confirm: []
  cancel: []
}>()

const dialogRef = ref<HTMLElement | null>(null)
const titleId = useId()
const messageId = useId()

function handleCancel(): void {
  if (props.loading) return
  emit('cancel')
}

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: handleCancel,
})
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
        @click="handleCancel"
      />

      <div
        ref="dialogRef"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="titleId"
        :aria-describedby="message ? messageId : undefined"
        class="relative w-full max-w-sm rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--foreground)]"
      >
        <div class="space-y-2">
          <h3 :id="titleId" class="font-semibold text-[var(--text-sm)]">
            {{ title }}
          </h3>
          <p
            v-if="message"
            :id="messageId"
            class="text-[var(--text-xs)] text-[var(--muted-foreground)] leading-[var(--leading-relaxed)] whitespace-pre-line"
          >
            {{ message }}
          </p>
        </div>

        <slot />

        <div class="flex justify-end gap-2 pt-1">
          <button
            type="button"
            :disabled="loading"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] disabled:opacity-50"
            @click="handleCancel"
          >
            {{ cancelLabel ?? t('common.cancel') }}
          </button>
          <button
            type="button"
            :disabled="loading"
            class="px-3 py-1.5 rounded-[var(--radius-sm)] font-semibold transition-colors disabled:opacity-50"
            :class="
              danger
                ? 'bg-[var(--danger)] hover:brightness-90 text-white'
                : 'bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)]'
            "
            @click="emit('confirm')"
          >
            {{ loading ? t('common.working') : (confirmLabel ?? t('common.confirm')) }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>
