<script setup lang="ts">
import { onMounted, onUnmounted, reactive, watch } from 'vue'
import type { PageEffect, PageSize, ReadDirection, ResolvedReaderSettings } from '@/types/models'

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

const form = reactive<{
  readDirection: ReadDirection
  pageSize: PageSize
  webtoonSideMargin: number
  pageEffect: PageEffect
}>({
  readDirection: 'RTL',
  pageSize: 2,
  webtoonSideMargin: 0,
  pageEffect: 'slide',
})

function syncFromProps(): void {
  form.readDirection = props.modelValue.readDirection ?? 'RTL'
  form.pageSize = props.modelValue.pageSize ?? 2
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

function handleKeydown(event: KeyboardEvent): void {
  if (props.open && event.key === 'Escape') {
    event.preventDefault()
    emit('close')
  }
}

onMounted(() => window.addEventListener('keydown', handleKeydown))
onUnmounted(() => window.removeEventListener('keydown', handleKeydown))

function handleSave(): void {
  const payload: Partial<ResolvedReaderSettings> = {
    readDirection: form.readDirection,
    pageSize: form.readDirection === 'TB' ? 1 : form.pageSize,
    pageEffect: form.pageEffect,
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
        class="relative w-full max-w-[var(--modal-max-width)] rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-4 text-[var(--text-xs)] text-[var(--foreground)]"
      >
        <!-- Header -->
        <div class="flex items-start justify-between gap-3 pb-2.5 border-b border-[var(--border)]">
          <div class="min-w-0">
            <h3 id="series-settings-title" class="text-[var(--text-sm)] font-semibold">
              시리즈 기본 보기 설정
            </h3>
            <p class="text-[var(--muted-foreground)] mt-0.5 truncate">{{ seriesTitle }}</p>
          </div>
          <button
            type="button"
            class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] shrink-0"
            @click="emit('close')"
          >
            닫기
          </button>
        </div>

        <!-- Form Fields -->
        <div class="space-y-3.5">
          <!-- Read Direction -->
          <div class="space-y-1.5">
            <label class="block text-[var(--muted-foreground)] font-medium">읽기 방향</label>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="opt in DIRECTION_OPTIONS"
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

          <!-- Page Size (Hidden in TB mode) -->
          <div v-if="form.readDirection !== 'TB'" class="space-y-1.5">
            <label class="block text-[var(--muted-foreground)] font-medium">페이지 보기</label>
            <div class="grid grid-cols-2 gap-2">
              <button
                v-for="opt in PAGE_SIZE_OPTIONS"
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

          <!-- Webtoon Side Margin (TB Mode) -->
          <div v-else class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <label for="series-webtoon-side-margin" class="text-[var(--muted-foreground)] font-medium">
                웹툰 좌우 여백
              </label>
              <span class="tabular-nums font-semibold">각 {{ form.webtoonSideMargin }}%</span>
            </div>
            <input
              id="series-webtoon-side-margin"
              v-model.number="form.webtoonSideMargin"
              type="range"
              min="0"
              max="40"
              :aria-valuetext="`한쪽당 ${form.webtoonSideMargin}%`"
              class="w-full accent-[var(--primary)] cursor-pointer"
            />
          </div>

          <!-- Page Effect -->
          <div class="space-y-1.5">
            <label class="block text-[var(--muted-foreground)] font-medium">페이지 전환 효과</label>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="opt in EFFECT_OPTIONS"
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
          <p
            class="text-[var(--text-2xs)] leading-[var(--leading-normal)] text-[var(--muted-foreground)] bg-[var(--background)] border border-[var(--border)] rounded-[var(--radius-md)] p-2.5"
          >
            이 설정은 시리즈 내 모든 권에 기본 적용됩니다. 양면 보기 시
            <strong class="text-[var(--foreground)]">첫 페이지 표지 단독</strong> 여부는 뷰어에서 각 권(책)마다 개별 저장됩니다.
          </p>
        </div>

        <!-- Footer -->
        <div class="flex items-center justify-between gap-2 pt-2.5 border-t border-[var(--border)]">
          <button
            type="button"
            class="text-[var(--muted-foreground)] hover:text-[var(--foreground)] underline underline-offset-2"
            :disabled="saving"
            @click="emit('reset')"
          >
            상위 기본값으로 초기화
          </button>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
              @click="emit('close')"
            >
              취소
            </button>
            <button
              type="button"
              :disabled="saving"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
              @click="handleSave"
            >
              {{ saving ? '저장 중...' : '저장' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
