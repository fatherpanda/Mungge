<script setup lang="ts">
import { t } from '@/i18n'
import { computed, reactive, ref, watch } from 'vue'
import { Translation } from 'vue-i18n'
import type { PageEffect, PageFitMode, PageSize, ReadDirection, ResolvedReaderSettings } from '@/types/models'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'

const props = withDefaults(
  defineProps<{
    open: boolean
    seriesTitle: string
    modelValue: Partial<ResolvedReaderSettings>
    saving?: boolean
  }>(),
  {
    saving: false,
  },
)

const emit = defineEmits<{
  close: []
  save: [payload: Partial<ResolvedReaderSettings>]
  reset: []
}>()

const directionOptions = computed<{ value: ReadDirection; label: string }[]>(() => [
  { value: 'RTL', label: t('readerSettings.rtl') },
  { value: 'LTR', label: t('readerSettings.ltr') },
  { value: 'TB', label: t('readerSettings.webtoon') },
])

const pageSizeOptions = computed<{ value: PageSize; label: string }[]>(() => [
  { value: 1, label: t('readerSettings.singlePage') },
  { value: 2, label: t('readerSettings.twoPageSpread') },
])

const fitModeOptions = computed<{ value: PageFitMode; label: string }[]>(() => [
  { value: 'screen', label: t('readerSettings.fitScreen') },
  { value: 'height', label: t('readerSettings.fitHeight') },
  { value: 'width', label: t('readerSettings.fitWidth') },
])

const effectOptions = computed<{ value: PageEffect; label: string }[]>(() => [
  { value: 'slide', label: t('readerSettings.slide') },
  { value: 'fade', label: t('readerSettings.fade') },
  { value: 'none', label: t('common.none') },
])

const form = reactive<{
  readDirection: ReadDirection
  pageSize: PageSize
  fitMode: PageFitMode
  webtoonSideMargin: number
  pageEffect: PageEffect
}>({
  readDirection: 'RTL',
  pageSize: 2,
  fitMode: 'screen',
  webtoonSideMargin: 0,
  pageEffect: 'slide',
})

function syncFromProps(): void {
  form.readDirection = props.modelValue.readDirection ?? 'RTL'
  form.pageSize = props.modelValue.pageSize ?? 2
  form.fitMode = props.modelValue.fitMode ?? 'screen'
  form.webtoonSideMargin = props.modelValue.webtoonSideMargin ?? 0
  form.pageEffect = props.modelValue.pageEffect ?? 'slide'
}

watch(
  () => [props.open, props.modelValue],
  () => {
    if (props.open) {
      syncFromProps()
    }
  },
  { immediate: true, deep: true },
)

const dialogRef = ref<HTMLElement | null>(null)

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

function handleSave(): void {
  const payload: Partial<ResolvedReaderSettings> = {
    readDirection: form.readDirection,
    pageSize: form.readDirection === 'TB' ? 1 : form.pageSize,
    pageEffect: form.pageEffect,
  }
  if (form.readDirection !== 'TB') {
    payload.fitMode = form.fitMode
  }
  if (form.readDirection === 'TB' && form.webtoonSideMargin !== (props.modelValue.webtoonSideMargin ?? 0)) {
    payload.webtoonSideMargin = form.webtoonSideMargin
  }
  emit('save', payload)
}
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open"
      role="dialog"
      aria-modal="true"
      aria-labelledby="series-settings-title"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center p-4"
    >
      <div
        class="absolute inset-0 bg-[var(--overlay-backdrop)]"
        aria-hidden="true"
        @click="emit('close')"
      />

      <div
        ref="dialogRef"
        class="relative w-full max-w-[var(--modal-max-width)] rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--text-xs)] text-[var(--foreground)]"
      >
        <!-- Header -->
        <div class="flex items-start justify-between gap-3 pb-2.5 border-b border-[var(--border)]">
          <div class="min-w-0">
            <h3 id="series-settings-title" class="text-[var(--text-sm)] font-semibold">
              {{ t('seriesSettings.defaultSeriesDisplaySettings') }}
            </h3>
            <p class="text-[var(--muted-foreground)] mt-0.5 truncate">{{ seriesTitle }}</p>
          </div>
          <button
            type="button"
            class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] shrink-0"
            @click="emit('close')"
          >
            {{ t('common.close') }}
          </button>
        </div>

        <!-- Form Fields -->
        <div class="space-y-3.5">
          <!-- Read Direction -->
          <div class="space-y-1.5">
            <label class="block text-[var(--muted-foreground)] font-medium">{{ t('readerSettings.readingDirection') }}</label>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="opt in directionOptions"
                :key="opt.value"
                type="button"
                class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                :class="
                  form.readDirection === opt.value
                    ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                    : 'bg-[var(--background)] border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--card-hover)]'
                "
                @click="form.readDirection = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>
          </div>

          <!-- Page Size & Fit Mode (Hidden in TB mode) -->
          <template v-if="form.readDirection !== 'TB'">
            <div class="space-y-1.5">
              <label class="block text-[var(--muted-foreground)] font-medium">{{ t('seriesSettings.pageView') }}</label>
              <div class="grid grid-cols-2 gap-2">
                <button
                  v-for="opt in pageSizeOptions"
                  :key="opt.value"
                  type="button"
                  class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                  :class="
                    form.pageSize === opt.value
                      ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                      : 'bg-[var(--background)] border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--card-hover)]'
                  "
                  @click="form.pageSize = opt.value"
                >
                  {{ opt.label }}
                </button>
              </div>
            </div>

            <div class="space-y-1.5">
              <label class="block text-[var(--muted-foreground)] font-medium">{{ t('readerSettings.fitMode') }}</label>
              <div class="grid grid-cols-3 gap-2">
                <button
                  v-for="opt in fitModeOptions"
                  :key="opt.value"
                  type="button"
                  class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                  :class="
                    form.fitMode === opt.value
                      ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                      : 'bg-[var(--background)] border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--card-hover)]'
                  "
                  @click="form.fitMode = opt.value"
                >
                  {{ opt.label }}
                </button>
              </div>
            </div>
          </template>

          <!-- Webtoon Side Margin (TB Mode) -->
          <div v-else class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <label for="series-webtoon-side-margin" class="text-[var(--muted-foreground)] font-medium">
                {{ t('readerSettings.webtoonSideMargins') }}
              </label>
              <span class="tabular-nums font-semibold">{{ t('readerSettings.sideMarginShort', { webtoonSideMargin: form.webtoonSideMargin }) }}</span>
            </div>
            <input
              id="series-webtoon-side-margin"
              v-model.number="form.webtoonSideMargin"
              type="range"
              min="0"
              max="40"
              :aria-valuetext="t('readerSettings.sideMarginHelp', { webtoonSideMargin: form.webtoonSideMargin })"
              class="w-full accent-[var(--primary)] cursor-pointer"
            />
          </div>

          <!-- Page Effect -->
          <div class="space-y-1.5">
            <label class="block text-[var(--muted-foreground)] font-medium">{{ t('readerSettings.pageTransitionEffect') }}</label>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="opt in effectOptions"
                :key="opt.value"
                type="button"
                class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                :class="
                  form.pageEffect === opt.value
                    ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                    : 'bg-[var(--background)] border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--card-hover)]'
                "
                @click="form.pageEffect = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>
          </div>

          <!-- Scope Hint -->
          <Translation
            keypath="seriesSettings.twoPageHelp"
            tag="p"
            scope="global"
            class="text-[var(--text-2xs)] leading-[var(--leading-normal)] text-[var(--muted-foreground)] bg-[var(--background)] border border-[var(--border)] rounded-[var(--radius-md)] p-2.5"
          >
            <template #setting>
              <strong class="text-[var(--foreground)]">{{ t('seriesSettings.twoPageHelpSetting') }}</strong>
            </template>
          </Translation>
        </div>

        <!-- Footer -->
        <div class="flex items-center justify-between gap-2 pt-2.5 border-t border-[var(--border)]">
          <button
            type="button"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] underline underline-offset-2"
            :disabled="saving"
            @click="emit('reset')"
          >
            {{ t('seriesSettings.resetToInheritedDefaults') }}
          </button>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
              @click="emit('close')"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="button"
              :disabled="saving"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
              @click="handleSave"
            >
              {{ saving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
