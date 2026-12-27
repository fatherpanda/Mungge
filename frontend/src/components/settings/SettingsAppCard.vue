<script setup lang="ts">
import { t } from '@/i18n'
import { ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { useFullscreen } from '@/composables/useFullscreen'
import { usePwaInstall } from '@/composables/usePwaInstall'
import { readSavedReaderDevice, writeSavedReaderDevice } from '@/composables/useReaderSettings'
import type { ReaderDeviceKey } from '@/types/models'

const {
  isFullscreen,
  isSupported: fullscreenSupported,
  toggleFullscreen,
} = useFullscreen()

const {
  isStandalone,
  canPromptInstall,
  isIosOrIpadOs,
  isSecureContext,
  promptInstall,
} = usePwaInstall()

const installing = ref(false)
const installFeedback = ref<{ message: string; failed: boolean } | null>(null)
const fullscreenFeedback = ref<{ message: string; failed: boolean } | null>(null)
const deviceProfile = ref<ReaderDeviceKey>(readSavedReaderDevice())
const deviceFeedback = ref<string | null>(null)

async function handleInstall(): Promise<void> {
  if (installing.value) return
  installing.value = true
  installFeedback.value = null
  try {
    const result = await promptInstall()
    if (result === 'accepted') {
      installFeedback.value = { message: t('appSettings.installAccepted'), failed: false }
    } else if (result === 'dismissed') {
      installFeedback.value = { message: t('appSettings.installDismissed'), failed: false }
    } else {
      installFeedback.value = { message: t('appSettings.installUnavailable'), failed: true }
    }
  } finally {
    installing.value = false
  }
}

async function handleToggleFullscreen(): Promise<void> {
  fullscreenFeedback.value = null
  const ok = await toggleFullscreen()
  if (!ok) {
    fullscreenFeedback.value = {
      message: fullscreenSupported.value
        ? t('reader.fullscreenFailed')
        : isStandalone.value
          ? t('reader.fullscreenAlreadyStandalone')
          : t('reader.fullscreenUnsupported'),
      failed: true,
    }
  }
}

function handleDeviceChange(event: Event): void {
  const next = (event.target as HTMLSelectElement).value as ReaderDeviceKey
  deviceProfile.value = next
  writeSavedReaderDevice(next)
  deviceFeedback.value = t('appSettings.deviceProfileSaved')
}
</script>

<template>
  <div class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-4">
    <div class="flex flex-wrap items-start justify-between gap-2">
      <div class="flex items-start gap-2.5 min-w-0">
        <div class="w-8 h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] inline-flex items-center justify-center shrink-0 text-[var(--primary)]">
          <AppIcon name="tablet" :size="16" />
        </div>
        <div class="min-w-0">
          <h2 class="text-[var(--text-sm)] font-semibold">{{ t('appSettings.title') }}</h2>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
            {{ t('appSettings.description') }}
          </p>
        </div>
      </div>
      <span
        class="px-2 py-0.5 rounded-[var(--radius-sm)] border text-[var(--text-2xs)] font-medium shrink-0"
        :style="
          isStandalone
            ? {
                backgroundColor: 'var(--success-subtle)',
                borderColor: 'var(--success-border)',
                color: 'var(--success-foreground)',
              }
            : {
                backgroundColor: 'var(--background)',
                borderColor: 'var(--border)',
                color: 'var(--muted-foreground)',
              }
        "
      >
        {{ isStandalone ? t('appSettings.modeStandalone') : t('appSettings.modeBrowser') }}
      </span>
    </div>

    <!-- Home Screen App Installation -->
    <div class="border-t border-[var(--border)] pt-3 space-y-2.5">
      <div class="font-semibold">{{ t('appSettings.installSectionTitle') }}</div>

      <p
        v-if="isStandalone"
        class="p-3 rounded-[var(--radius-md)] border text-[var(--text-xs)]"
        style="
          background-color: var(--success-subtle);
          border-color: var(--success-border);
          color: var(--success-foreground);
        "
      >
        {{ t('appSettings.alreadyInstalled') }}
      </p>

      <template v-else>
        <div v-if="canPromptInstall" class="flex flex-wrap items-center gap-2">
          <button
            type="button"
            :disabled="installing"
            class="h-9 px-3.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50 inline-flex items-center gap-1.5"
            @click="handleInstall"
          >
            <AppIcon name="tablet" :size="15" />
            <span>{{ installing ? t('common.working') : t('appSettings.installButton') }}</span>
          </button>
          <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ t('appSettings.installPromptHelp') }}
          </span>
        </div>

        <div
          v-else-if="isIosOrIpadOs"
          class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)] space-y-1.5"
        >
          <div class="font-medium">{{ t('appSettings.iosGuideTitle') }}</div>
          <ol class="list-decimal list-inside space-y-1 text-[var(--muted-foreground)]">
            <li>{{ t('appSettings.iosGuideStep1') }}</li>
            <li>{{ t('appSettings.iosGuideStep2') }}</li>
            <li>{{ t('appSettings.iosGuideStep3') }}</li>
          </ol>
        </div>

        <div
          v-else
          class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] border border-[var(--card-border)] space-y-1.5"
        >
          <div class="font-medium">{{ t('appSettings.browserGuideTitle') }}</div>
          <p class="text-[var(--muted-foreground)]">{{ t('appSettings.browserGuideBody') }}</p>
        </div>

        <p
          v-if="!isSecureContext"
          class="p-3 rounded-[var(--radius-md)] border text-[var(--text-2xs)]"
          style="
            background-color: var(--warning-subtle);
            border-color: var(--warning-border);
            color: var(--warning-foreground);
          "
        >
          {{ t('appSettings.insecureContextWarning') }}
        </p>
      </template>

      <p
        v-if="installFeedback"
        :role="installFeedback.failed ? 'alert' : 'status'"
        :class="installFeedback.failed ? 'text-[var(--danger-foreground)]' : 'text-[var(--muted-foreground)]'"
      >
        {{ installFeedback.message }}
      </p>
    </div>

    <!-- Fullscreen Mode -->
    <div class="border-t border-[var(--border)] pt-3 space-y-2">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <div class="font-semibold">{{ t('appSettings.fullscreenSectionTitle') }}</div>
          <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
            {{
              fullscreenSupported
                ? t('appSettings.fullscreenShortcutHelp')
                : isStandalone
                  ? t('reader.fullscreenAlreadyStandalone')
                  : t('appSettings.fullscreenUnsupportedHelp')
            }}
          </p>
        </div>
        <button
          v-if="fullscreenSupported"
          type="button"
          :aria-pressed="isFullscreen"
          class="h-9 px-3 rounded-[var(--radius-sm)] border font-medium inline-flex items-center gap-1.5 transition-colors shrink-0"
          :class="
            isFullscreen
              ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)]'
              : 'bg-[var(--background)] border-[var(--border)] text-[var(--foreground)] hover:bg-[var(--card-hover)]'
          "
          @click="handleToggleFullscreen"
        >
          <AppIcon :name="isFullscreen ? 'minimize' : 'maximize'" :size="15" />
          <span>{{ isFullscreen ? t('appSettings.exitFullscreen') : t('appSettings.enterFullscreen') }}</span>
        </button>
      </div>
      <p
        v-if="fullscreenFeedback"
        role="status"
        :class="fullscreenFeedback.failed ? 'text-[var(--danger-foreground)]' : 'text-[var(--muted-foreground)]'"
      >
        {{ fullscreenFeedback.message }}
      </p>
    </div>

    <!-- Device Reader Profile -->
    <div class="border-t border-[var(--border)] pt-3 space-y-2">
      <label for="app-settings-device-profile" class="block font-semibold">
        {{ t('appSettings.deviceProfileTitle') }}
      </label>
      <p id="app-settings-device-profile-help" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
        {{ t('appSettings.deviceProfileHelp') }}
      </p>
      <div class="flex flex-wrap items-center gap-2">
        <select
          id="app-settings-device-profile"
          :value="deviceProfile"
          aria-describedby="app-settings-device-profile-help"
          class="h-9 px-2.5 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)]"
          @change="handleDeviceChange"
        >
          <option value="DEFAULT">{{ t('readerSettings.deviceDefault') }}</option>
          <option value="PHONE">{{ t('readerSettings.devicePhone') }}</option>
          <option value="TABLET">{{ t('readerSettings.deviceTablet') }}</option>
          <option value="PC">PC</option>
        </select>
        <span v-if="deviceFeedback" role="status" class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">
          {{ deviceFeedback }}
        </span>
      </div>
    </div>
  </div>
</template>
