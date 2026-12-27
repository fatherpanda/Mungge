<script setup lang="ts">
import { t } from '@/i18n'
import { computed, ref, watch } from 'vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import type {
  PageEffect,
  PageFitMode,
  PageSize,
  ReadDirection,
  ReaderScopeType,
  ReaderDeviceKey,
  ReaderSettingKey,
  ReaderSettingSources,
  ResolvedReaderSettings,
} from '@/types/models'

const props = withDefaults(
  defineProps<{
    open: boolean
    settings: ResolvedReaderSettings
    sources: ReaderSettingSources
    pendingResets: ReaderSettingKey[]
    saving?: boolean
    deviceKey: ReaderDeviceKey
    isAdmin?: boolean
    saveAsPublic?: boolean
  }>(),
  {
    saving: false,
    isAdmin: false,
    saveAsPublic: false,
  },
)

const emit = defineEmits<{
  close: []
  save: []
  'update-field': [key: ReaderSettingKey, value: ResolvedReaderSettings[ReaderSettingKey]]
  'reset-field': [key: ReaderSettingKey]
  'set-cover': []
  'select-device': [key: ReaderDeviceKey]
  'clear-device': []
  'update:save-as-public': [value: boolean]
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

const backgroundThemes = computed<{ value: string; label: string; cssVar: string }[]>(() => [
  { value: '#ffffff', label: t('readerSettings.white'), cssVar: 'var(--reader-bg-white)' },
  { value: '#f4ecd8', label: t('readerSettings.paper'), cssVar: 'var(--reader-bg-paper)' },
  { value: '#111215', label: t('readerSettings.darkBlack'), cssVar: 'var(--reader-bg-black)' },
  { value: '#27272a', label: t('readerSettings.darkGray'), cssVar: 'var(--reader-bg-gray)' },
  { value: '#2b2620', label: t('readerSettings.darkSepia'), cssVar: 'var(--reader-bg-sepia)' },
])

const isWebtoonMode = computed(() => props.settings.readDirection === 'TB')
const showFirstPageSingle = computed(() => !isWebtoonMode.value && props.settings.pageSize === 2)
const advanced = ref(false)
watch(() => props.open, () => { advanced.value = false })
const webtoonSideMargin = computed(() => props.settings.webtoonSideMargin)
const sliders = [
  { key: 'brightness', min: 50, max: 150, unit: '%' },
  { key: 'contrast', min: 50, max: 150, unit: '%' },
  { key: 'gutter', min: 0, max: 64, unit: 'px' },
] as const
const dialogRef = ref<HTMLElement | null>(null)

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

function scopeLabel(scope: ReaderScopeType): string {
  if (scope === 'CHAPTER') return t('readerSettings.saveForThisVolume')
  if (scope === 'SERIES') return t('readerSettings.saveForSeries')
  return t('readerSettings.libraryDefault')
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

function onSaveAsPublicChange(event: Event): void {
  const checked = (event.target as HTMLInputElement).checked
  emit('update:save-as-public', checked)
}

</script>

<template>
  <div
    v-if="open"
    role="dialog"
    aria-modal="true"
    aria-labelledby="reader-settings-popup-title"
    class="fixed inset-0 z-[var(--z-reader-popup)] flex justify-end items-end"
  >
    <div
      class="absolute inset-0"
      aria-hidden="true"
      @click="emit('close')"
    />

    <div
      ref="dialogRef"
      class="relative flex flex-col w-full sm:max-w-[22rem] h-[66dvh] sm:h-dvh rounded-t-[var(--radius-lg)] sm:rounded-none bg-[var(--reader-popup-bg)]/95 text-[var(--reader-text)] border-l border-[var(--reader-popup-border)] shadow-[var(--shadow-modal)] text-[var(--text-xs)] pt-[max(1rem,env(safe-area-inset-top))] pb-[env(safe-area-inset-bottom)]"
    >
      <div class="px-4">
        <!-- Header -->
        <div class="flex items-start justify-between gap-3 pb-2.5 border-b border-[var(--reader-chrome-border)]">
          <div>
            <h3 id="reader-settings-popup-title" class="text-[var(--text-sm)] font-semibold">
              {{ t('readerSettings.readerDisplaySettings') }}
            </h3>
            <p class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5">
              {{ t('readerSettings.previewHelp') }}
            </p>
          </div>
          <button
            type="button"
            class="px-2.5 py-1 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)] shrink-0"
            @click="emit('close')"
          >
            {{ t('common.close') }}
          </button>
        </div>

        <div class="flex gap-4">
          <button v-for="tab in [false, true]" :key="String(tab)" type="button" :aria-pressed="advanced === tab"
            class="py-2.5 border-b-2 font-semibold" :class="advanced === tab ? 'border-[var(--primary)]' : 'border-transparent text-[var(--reader-text-muted)]'"
            @click="advanced = tab">
            {{ t(tab ? 'readerSettings.advanced' : 'readerSettings.basic') }}
          </button>
        </div>
      </div>
      <fieldset :disabled="saving" class="min-h-0 min-w-0 flex-1 overflow-y-auto overscroll-contain px-4 py-3 space-y-4">
        <template v-if="!advanced">
          <label class="flex flex-wrap items-center gap-2 text-sm">
            {{ t('readerSettings.deviceProfile') }}
            <select :value="deviceKey" :disabled="saving" class="rounded border border-[var(--reader-popup-border)] bg-[var(--reader-control-bg)] px-2 py-1"
              @change="emit('select-device', ($event.target as HTMLSelectElement).value as ReaderDeviceKey)">
              <option value="DEFAULT">{{ t('readerSettings.deviceDefault') }}</option>
              <option value="PHONE">{{ t('readerSettings.devicePhone') }}</option>
              <option value="TABLET">{{ t('readerSettings.deviceTablet') }}</option>
              <option value="PC">PC</option>
            </select>
            <button v-if="deviceKey !== 'DEFAULT'" type="button" :disabled="saving" class="underline" @click="emit('clear-device')">
              {{ t('readerSettings.clearDeviceProfile') }}
            </button>
          </label>
          <label
            v-if="isAdmin"
            class="flex items-start gap-2.5 p-2.5 rounded-[var(--radius-md)] border border-[var(--reader-chrome-border)] bg-[var(--reader-control-bg)]"
            :class="deviceKey !== 'DEFAULT' ? 'opacity-60 cursor-not-allowed' : 'cursor-pointer'"
          >
            <input
              type="checkbox"
              :checked="saveAsPublic && deviceKey === 'DEFAULT'"
              :disabled="saving || deviceKey !== 'DEFAULT'"
              class="mt-0.5 w-4 h-4 accent-[var(--primary)] cursor-pointer disabled:cursor-not-allowed shrink-0"
              @change="onSaveAsPublicChange"
            />
            <span class="min-w-0">
              <span class="block font-medium text-[var(--reader-text)]">
                {{ t('reader.saveAsSharedDefault') }}
              </span>
              <span class="block text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5">
                {{
                  deviceKey !== 'DEFAULT'
                    ? t('reader.sharedDefaultPersonalDeviceHint')
                    : t('reader.saveAsSharedDefaultHelp')
                }}
              </span>
            </span>
          </label>
          <!-- Per-Book Setting: First Page Single (2P only) -->
          <div
            v-if="showFirstPageSingle"
            class="p-3 rounded-[var(--radius-md)] bg-[var(--reader-control-bg)] border border-[var(--reader-chrome-border)] flex items-center justify-between gap-3"
          >
            <div class="min-w-0">
              <div class="font-medium flex flex-wrap items-center gap-1.5">
                <span>{{ t('readerSettings.firstPageAlone') }}</span>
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
                  {{ t('readerSettings.restore') }}
                </button>
              </div>
              <div class="text-[var(--text-2xs)] text-[var(--reader-text-muted)] mt-0.5">
                {{ t('readerSettings.firstPageAloneHelp') }}
              </div>
            </div>
            <input
              type="checkbox"
              :checked="settings.firstPageSingle"
              :aria-label="t('readerSettings.firstPageAlone')"
              class="w-4 h-4 accent-[var(--primary)] cursor-pointer shrink-0"
              @change="onFirstPageChange"
            />
          </div>

          <!-- Series-Level Settings -->
          <div class="space-y-3.5">
            <!-- Read Direction -->
            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <span class="font-medium text-[var(--reader-text-muted)]">{{ t('readerSettings.readingDirection') }}</span>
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
                    {{ t('readerSettings.restore') }}
                  </button>
                </div>
              </div>
              <div class="grid grid-cols-3 gap-2">
                <button
                  v-for="opt in directionOptions"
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

            <!-- Page Size & Fit Mode (Paged Mode) -->
            <template v-if="!isWebtoonMode">
              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <span class="font-medium text-[var(--reader-text-muted)]">{{ t('readerSettings.pageLayout') }}
                    <small class="ml-1 rounded bg-[var(--reader-control-bg)] px-1.5 py-0.5 text-[var(--link)]">{{ t('readerSettings.byDevice') }}</small>
                  </span>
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
                      {{ t('readerSettings.restore') }}
                    </button>
                  </div>
                </div>
                <div class="grid grid-cols-2 gap-2">
                  <button
                    v-for="opt in pageSizeOptions"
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

              <!-- Page Fit Mode (Paged Mode) -->
              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <span class="font-medium text-[var(--reader-text-muted)]">{{ t('readerSettings.fitMode') }}
                    <small class="ml-1 rounded bg-[var(--reader-control-bg)] px-1.5 py-0.5 text-[var(--link)]">{{ t('readerSettings.byDevice') }}</small>
                  </span>
                  <div class="flex items-center gap-1.5">
                    <span
                      class="px-1.5 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium"
                      :style="scopeStyle(sources.fitMode)"
                    >
                      {{ scopeLabel(sources.fitMode) }}
                    </span>
                    <button
                      v-if="sources.fitMode !== 'LIBRARY'"
                      type="button"
                      class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)] underline underline-offset-2"
                      :disabled="saving"
                      @click="emit('reset-field', 'fitMode')"
                    >
                      {{ t('readerSettings.restore') }}
                    </button>
                  </div>
                </div>
                <div class="grid grid-cols-3 gap-2">
                  <button
                    v-for="opt in fitModeOptions"
                    :key="opt.value"
                    type="button"
                    class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                    :class="
                      settings.fitMode === opt.value
                        ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-semibold'
                        : 'bg-[var(--reader-control-bg)] border-[var(--reader-control-border)] text-[var(--reader-text)] hover:bg-[var(--reader-control-hover)]'
                    "
                    @click="emit('update-field', 'fitMode', opt.value)"
                  >
                    {{ opt.label }}
                  </button>
                </div>
              </div>
            </template>

            <!-- Webtoon Side Margin (TB Mode) -->
            <div
              v-else
              class="space-y-2 p-3 rounded-[var(--radius-md)] bg-[var(--reader-control-bg)] border border-[var(--reader-chrome-border)]"
            >
              <div class="flex items-center justify-between gap-2">
                <label for="reader-webtoon-side-margin" class="font-medium text-[var(--reader-text-muted)]">
                  {{ t('readerSettings.webtoonSideMargins') }}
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
                    {{ t('readerSettings.restore') }}
                  </button>
                  <span class="font-mono-code tabular-nums text-[var(--info-foreground)] font-semibold ml-1">
                    {{ t('readerSettings.sideMarginShort', { webtoonSideMargin }) }}
                  </span>
                </div>
              </div>

              <input
                id="reader-webtoon-side-margin"
                type="range"
                min="0"
                max="40"
                :value="webtoonSideMargin"
                :aria-valuetext="t('readerSettings.sideMarginHelp', { webtoonSideMargin })"
                :disabled="saving"
                class="w-full accent-[var(--primary)] cursor-pointer"
                @input="emit('update-field', 'webtoonSideMargin', ($event.target as HTMLInputElement).valueAsNumber)"
              />
            </div>

            <!-- Page Transition Effect -->
            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <span class="font-medium text-[var(--reader-text-muted)]">{{ t('readerSettings.pageTransitionEffect') }}</span>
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
                    {{ t('readerSettings.restore') }}
                  </button>
                </div>
              </div>
              <div class="grid grid-cols-3 gap-2">
                <button
                  v-for="opt in effectOptions"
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

            <!-- Background Theme -->
            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <span class="font-medium text-[var(--reader-text-muted)]">{{ t('readerSettings.backgroundTheme') }}</span>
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
                    {{ t('readerSettings.restore') }}
                  </button>
                </div>
              </div>
              <div class="grid grid-cols-3 gap-2">
                <button
                  v-for="theme in backgroundThemes"
                  :key="theme.value"
                  type="button"
                  class="py-2 rounded-[var(--radius-sm)] border text-center transition-colors"
                  :style="{ backgroundColor: theme.cssVar, color: ['#ffffff', '#f4ecd8'].includes(theme.value) ? '#222' : 'white' }"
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

        </template>
        <template v-else>
          <div v-for="slider in sliders" :key="slider.key" class="space-y-2">
            <div class="flex items-center justify-between">
              <label :for="slider.key">{{ t(`readerSettings.${slider.key}`) }}</label>
              <button v-if="sources[slider.key] !== 'LIBRARY'" class="text-[var(--link)] underline"
                @click="emit('reset-field', slider.key)">{{ t('readerSettings.restore') }}</button>
              <output :for="slider.key" class="tabular-nums">{{ settings[slider.key] }}{{ slider.unit }}</output>
            </div>
            <input type="range" :id="slider.key" :min="slider.min" :max="slider.max" :value="settings[slider.key]"
              class="w-full accent-[var(--primary)]"
              @input="emit('update-field', slider.key, ($event.target as HTMLInputElement).valueAsNumber)">
          </div>
          <label class="flex items-center justify-between">
            {{ t('readerSettings.autoHide') }}
            <select :value="settings.autoHideMs" class="rounded bg-[var(--reader-control-bg)] px-2 py-1"
              @change="emit('update-field', 'autoHideMs', Number(($event.target as HTMLSelectElement).value))">
              <option v-for="ms in [0, 2000, 3500, 5000, 10000]" :key="ms" :value="ms">
                {{ ms ? t('readerSettings.seconds', { seconds: ms / 1000 }) : t('readerSettings.off') }}
              </option>
            </select>
          </label>
          <button v-if="sources.autoHideMs !== 'LIBRARY'" class="text-[var(--link)] underline"
            @click="emit('reset-field', 'autoHideMs')">{{ t('readerSettings.restore') }}</button>
        </template>
      </fieldset>
      <p v-if="pendingResets.length" class="px-4 py-1 text-[var(--reader-text-muted)]">
        {{ t('readerSettings.pendingReset', { count: pendingResets.length }) }}
      </p>
      <!-- Footer -->
      <div class="flex items-center gap-2 p-3 border-t border-[var(--reader-chrome-border)]">
        <button
          type="button"
          class="sm:hidden px-3 py-1.5 rounded-[var(--radius-sm)] bg-[var(--reader-control-bg)] hover:bg-[var(--reader-control-hover)]"
          @click="emit('set-cover')"
        >
          {{ t('readerSettings.useCurrentPageAsCover') }}
        </button>
        <button
          type="button"
          class="ml-auto px-3 py-2"
          :disabled="saving"
          @click="emit('close')"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          :disabled="saving"
          class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold"
          @click="emit('save')"
        >
          {{ t('common.save') }}
        </button>
      </div>
    </div>
  </div>
</template>
