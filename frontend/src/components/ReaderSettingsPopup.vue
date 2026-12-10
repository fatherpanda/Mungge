<script setup lang="ts">
import { computed, ref } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type {
  PageEffect,
  PageSize,
  ReadDirection,
  ReaderScopeType,
  ReaderSettingKey,
  ReaderSettingSources,
  ResolvedReaderSettings,
} from '@/types/models'

const props = withDefaults(
  defineProps<{
    open: boolean
    settings: ResolvedReaderSettings
    sources: ReaderSettingSources
    saving?: boolean
  }>(),
  {
    saving: false,
  },
)

const emit = defineEmits<{
  close: []
  'update-field': [key: ReaderSettingKey, value: ResolvedReaderSettings[ReaderSettingKey]]
  'reset-field': [key: ReaderSettingKey]
  'set-cover': []
}>()

const DIRECTION_OPTIONS: { value: ReadDirection; label: string }[] = [
  { value: 'RTL', label: '우→좌 (RTL)' },
  { value: 'LTR', label: '좌→우 (LTR)' },
  { value: 'TB', label: '웹툰 (TB)' },
]

const PAGE_SIZE_OPTIONS: { value: PageSize; label: string }[] = [
  { value: 1, label: '1P (단면)' },
  { value: 2, label: '2P (양면)' },
]

const EFFECT_OPTIONS: { value: PageEffect; label: string }[] = [
  { value: 'slide', label: 'Slide' },
  { value: 'fade', label: 'Fade' },
  { value: 'none', label: '없음' },
]

const BG_THEMES: { value: string; label: string; cssVar: string }[] = [
  { value: '#111215', label: '다크 블랙', cssVar: 'var(--reader-bg-black)' },
  { value: '#27272a', label: '다크 그레이', cssVar: 'var(--reader-bg-gray)' },
  { value: '#2b2620', label: '세피아 다크', cssVar: 'var(--reader-bg-sepia)' },
]

const isWebtoonMode = computed(() => props.settings.readDirection === 'TB')
const showFirstPageSingle = computed(() => !isWebtoonMode.value && props.settings.pageSize === 2)
const webtoonMarginDraft = ref<number | null>(null)
const webtoonSideMargin = computed(() => webtoonMarginDraft.value ?? props.settings.webtoonSideMargin)
const dialogRef = ref<HTMLElement | null>(null)

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

function scopeLabel(scope: ReaderScopeType): string {
  if (scope === 'CHAPTER') return '이 권에만 저장'
  if (scope === 'SERIES') return '시리즈 저장'
  return '라이브러리 기본'
}

function scopeStyle(scope: ReaderScopeType): Record<string, string> {
  if (scope === 'CHAPTER') {
    return {
      backgroundColor: 'var(--scope-chapter-bg)',
      color: 'var(--scope-chapter-fg)',
      borderColor: 'var(--scope-chapter-border)',
    }
  }
  if (scope === 'SERIES') {
    return {
      backgroundColor: 'var(--scope-series-bg)',
      color: 'var(--scope-series-fg)',
      borderColor: 'var(--scope-series-border)',
    }
  }
  return {
    backgroundColor: 'var(--scope-library-bg)',
    color: 'var(--scope-library-fg)',
    borderColor: 'var(--scope-library-border)',
  }
}

function onFirstPageChange(event: Event): void {
  const checked = (event.target as HTMLInputElement).checked
  emit('update-field', 'firstPageSingle', checked)
}

function onWebtoonSliderInput(event: Event): void {
  webtoonMarginDraft.value = (event.target as HTMLInputElement).valueAsNumber
}

function onWebtoonSliderChange(event: Event): void {
  const value = (event.target as HTMLInputElement).valueAsNumber
  webtoonMarginDraft.value = null
  emit('update-field', 'webtoonSideMargin', value)
}
</script>

<template>
  <div
    v-if="open"
    role="dialog"
    aria-modal="true"
    aria-labelledby="reader-settings-popup-title"
    class="fixed inset-0 z-[var(--z-reader-popup)] flex items-center justify-center p-4"
  >
    <div
      class="absolute inset-0 bg-[var(--overlay-backdrop)]"
      aria-hidden="true"
      @click="emit('close')"
    />

    <div
      ref="dialogRef"
      class="relative w-full max-w-[var(--modal-max-width)] rounded-[var(--radius-lg)] bg-[var(--reader-popup-bg)] text-[var(--reader-text)] border border-[var(--reader-popup-border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--text-xs)] max-h-[90vh] overflow-y-auto"
    >
      <!-- Header -->
      <div class="flex items-start justify-between gap-3 pb-2.5 border-b border-[var(--reader-chrome-border)]">
        <div>
          <h3 id="reader-settings-popup-title" class="text-[var(--text-sm)] font-semibold">
            뷰어 보기 설정
          </h3>
          <p class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5">
            변경 즉시 뷰어에 적용되고 자동 저장됩니다.
          </p>
        </div>
        <button
          type="button"
          class="px-2.5 py-1 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] shrink-0"
          @click="emit('close')"
        >
          닫기
        </button>
      </div>

      <!-- Per-Book Setting: First Page Single (2P only) -->
      <div
        v-if="showFirstPageSingle"
        class="p-3 rounded-[var(--radius-md)] bg-[var(--reader-control-bg)] border border-[var(--reader-chrome-border)] flex items-center justify-between gap-3"
      >
        <div class="min-w-0">
          <div class="font-medium flex flex-wrap items-center gap-1.5">
            <span>첫 페이지 표지 단독 표시</span>
            <span
              class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
              :style="scopeStyle(sources.firstPageSingle)"
            >
              {{ scopeLabel(sources.firstPageSingle) }}
            </span>
            <button
              v-if="sources.firstPageSingle !== 'LIBRARY'"
              type="button"
              class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
              :disabled="saving"
              @click="emit('reset-field', 'firstPageSingle')"
            >
              복원
            </button>
          </div>
          <div class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5">
            양면(2P) 보기 시 1페이지를 한 장만 표시할지 결정합니다.
          </div>
        </div>
        <input
          type="checkbox"
          :checked="settings.firstPageSingle"
          aria-label="첫 페이지 표지 단독 표시"
          class="w-4 h-4 accent-[var(--primary)] cursor-pointer shrink-0"
          @change="onFirstPageChange"
        />
      </div>

      <!-- Series-Level Settings -->
      <div class="space-y-3.5">
        <!-- Read Direction -->
        <div class="space-y-1.5">
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium text-[var(--reader-text-muted)]">읽기 방향</span>
            <div class="flex items-center gap-1.5">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                :style="scopeStyle(sources.readDirection)"
              >
                {{ scopeLabel(sources.readDirection) }}
              </span>
              <button
                v-if="sources.readDirection !== 'LIBRARY'"
                type="button"
                class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                :disabled="saving"
                @click="emit('reset-field', 'readDirection')"
              >
                복원
              </button>
            </div>
          </div>
          <div class="grid grid-cols-3 gap-2">
            <button
              v-for="opt in DIRECTION_OPTIONS"
              :key="opt.value"
              type="button"
              class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
              :class="
                settings.readDirection === opt.value
                  ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                  : 'bg-[var(--reader-control-bg)] border-[var(--reader-control-border)] text-[var(--reader-text)] hover:bg-[var(--reader-control-hover)]'
              "
              @click="emit('update-field', 'readDirection', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <!-- Page Size (Paged Mode) -->
        <div v-if="!isWebtoonMode" class="space-y-1.5">
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium text-[var(--reader-text-muted)]">페이지 분할</span>
            <div class="flex items-center gap-1.5">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                :style="scopeStyle(sources.pageSize)"
              >
                {{ scopeLabel(sources.pageSize) }}
              </span>
              <button
                v-if="sources.pageSize !== 'LIBRARY'"
                type="button"
                class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                :disabled="saving"
                @click="emit('reset-field', 'pageSize')"
              >
                복원
              </button>
            </div>
          </div>
          <div class="grid grid-cols-2 gap-2">
            <button
              v-for="opt in PAGE_SIZE_OPTIONS"
              :key="opt.value"
              type="button"
              class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
              :class="
                settings.pageSize === opt.value
                  ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                  : 'bg-[var(--reader-control-bg)] border-[var(--reader-control-border)] text-[var(--reader-text)] hover:bg-[var(--reader-control-hover)]'
              "
              @click="emit('update-field', 'pageSize', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <!-- Webtoon Side Margin (TB Mode) -->
        <div
          v-else
          class="space-y-2 p-3 rounded-[var(--radius-md)] bg-[var(--reader-control-bg)] border border-[var(--reader-chrome-border)]"
        >
          <div class="flex items-center justify-between gap-2">
            <label for="reader-webtoon-side-margin" class="font-medium text-[var(--reader-text-muted)]">
              웹툰 좌우 여백
            </label>
            <div class="flex items-center gap-1.5">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                :style="scopeStyle(sources.webtoonSideMargin)"
              >
                {{ scopeLabel(sources.webtoonSideMargin) }}
              </span>
              <button
                v-if="sources.webtoonSideMargin !== 'LIBRARY'"
                type="button"
                class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                :disabled="saving"
                @click="emit('reset-field', 'webtoonSideMargin')"
              >
                복원
              </button>
              <span class="font-mono-code tabular-nums text-[var(--info-foreground)] font-semibold ml-1">
                각 {{ webtoonSideMargin }}%
              </span>
            </div>
          </div>

          <input
            id="reader-webtoon-side-margin"
            type="range"
            min="0"
            max="40"
            :value="webtoonSideMargin"
            :aria-valuetext="`한쪽당 ${webtoonSideMargin}%`"
            :disabled="saving"
            class="w-full accent-[var(--primary)] cursor-pointer"
            @input="onWebtoonSliderInput"
            @change="onWebtoonSliderChange"
            @blur="webtoonMarginDraft = null"
          />
        </div>

        <!-- Page Transition Effect -->
        <div class="space-y-1.5">
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium text-[var(--reader-text-muted)]">페이지 전환 효과</span>
            <div class="flex items-center gap-1.5">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                :style="scopeStyle(sources.pageEffect)"
              >
                {{ scopeLabel(sources.pageEffect) }}
              </span>
              <button
                v-if="sources.pageEffect !== 'LIBRARY'"
                type="button"
                class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                :disabled="saving"
                @click="emit('reset-field', 'pageEffect')"
              >
                복원
              </button>
            </div>
          </div>
          <div class="grid grid-cols-3 gap-2">
            <button
              v-for="opt in EFFECT_OPTIONS"
              :key="opt.value"
              type="button"
              class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
              :class="
                settings.pageEffect === opt.value
                  ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                  : 'bg-[var(--reader-control-bg)] border-[var(--reader-control-border)] text-[var(--reader-text)] hover:bg-[var(--reader-control-hover)]'
              "
              @click="emit('update-field', 'pageEffect', opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <!-- Background Theme (3 Reader Swatches) -->
        <div class="space-y-1.5">
          <div class="flex items-center justify-between gap-2">
            <span class="font-medium text-[var(--reader-text-muted)]">배경 테마</span>
            <div class="flex items-center gap-1.5">
              <span
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                :style="scopeStyle(sources.backgroundTheme)"
              >
                {{ scopeLabel(sources.backgroundTheme) }}
              </span>
              <button
                v-if="sources.backgroundTheme !== 'LIBRARY'"
                type="button"
                class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                :disabled="saving"
                @click="emit('reset-field', 'backgroundTheme')"
              >
                복원
              </button>
            </div>
          </div>
          <div class="grid grid-cols-3 gap-2">
            <button
              v-for="theme in BG_THEMES"
              :key="theme.value"
              type="button"
              class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
              :style="{ backgroundColor: theme.cssVar }"
              :class="
                settings.backgroundTheme === theme.value
                  ? 'border-[var(--primary)] ring-1 ring-[var(--primary)] font-semibold text-white'
                  : 'border-[var(--reader-control-border)] text-[var(--reader-text)] hover:border-white/40'
              "
              @click="emit('update-field', 'backgroundTheme', theme.value)"
            >
              {{ theme.label }}
            </button>
          </div>
        </div>
      </div>

      <!-- Footer -->
      <div class="flex items-center justify-between pt-2.5 border-t border-[var(--reader-chrome-border)]">
        <button
          type="button"
          class="sm:hidden px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)]"
          @click="emit('set-cover')"
        >
          현재 페이지 표지 지정
        </button>
        <button
          type="button"
          class="ml-auto px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold"
          @click="emit('close')"
        >
          완료
        </button>
      </div>
    </div>
  </div>
</template>
