<script setup lang="ts">
import { ref } from 'vue'
import { getMe, issueReaderKey, revokeReaderKey, type ReaderService } from '@/api/auth'
import ConfirmModal from '@/components/ConfirmModal.vue'
import { t } from '@/i18n'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const services = [
  { id: 'OPDS', name: 'OPDS', flag: 'hasApiKey' },
  { id: 'MIHON', name: 'Mihon', flag: 'hasMihonKey' },
  { id: 'KOREADER', name: 'KOReader', flag: 'hasKoreaderKey' },
] as const
type Service = typeof services[number]
const pending = ref<{ service: Service; revoke: boolean } | null>(null)
const busy = ref(false)
const error = ref('')
const copied = ref('')
const keys = ref<Partial<Record<ReaderService, string>>>({})
const origin = window.location.origin

async function apply(): Promise<void> {
  if (busy.value || !pending.value) return
  const { service, revoke } = pending.value
  busy.value = true
  error.value = ''
  copied.value = ''
  try {
    if (revoke) {
      await revokeReaderKey(service.id)
      delete keys.value[service.id]
    } else {
      keys.value[service.id] = await issueReaderKey(service.id)
    }
    if (auth.user) auth.user[service.flag] = !revoke
    try {
      auth.user = await getMe()
    } catch {
      error.value = t('readerKeys.refreshError')
    }
  } catch {
    error.value = t('readerKeys.error')
  } finally {
    pending.value = null
    busy.value = false
  }
}

async function copy(value: string, label: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(value)
    copied.value = label
    setTimeout(() => { copied.value = '' }, 1800)
  } catch {
    error.value = t('account.couldNotCopyToTheClipboard')
  }
}
</script>

<template>
  <section class="p-4 rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] space-y-3">
    <h2 class="text-[var(--text-sm)] font-semibold">{{ t('readerKeys.title') }}</h2>
    <p v-if="auth.user?.sharedLegacyKey" class="text-[var(--warning-foreground)]">{{ t('readerKeys.legacy') }}</p>
    <p v-if="error" role="alert" class="text-[var(--danger-foreground)]">{{ error }}</p>
    <article v-for="service in services" :key="service.id" :aria-label="service.name"
      class="space-y-2 pt-3 border-t border-[var(--card-border)]">
      <div class="flex flex-wrap items-center gap-2">
        <h3 class="font-semibold">{{ service.name }}</h3>
        <span class="mr-auto text-[var(--muted-foreground)]">
          {{ t(auth.user?.[service.flag] ? 'users.issued' : 'users.notIssued') }}
        </span>
        <button v-if="auth.user?.[service.flag]" type="button" :disabled="busy"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--danger-foreground)] hover:bg-[var(--danger-subtle)]"
          @click="pending = { service, revoke: true }">{{ t('readerKeys.revoke') }}</button>
        <button type="button" :disabled="busy"
          class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--card-hover)]"
          @click="pending = { service, revoke: false }">
          {{ t(auth.user?.[service.flag] ? 'readerKeys.rotate' : 'readerKeys.issue') }}
        </button>
      </div>
      <p class="text-[var(--muted-foreground)]">{{ t(`readerKeys.${service.id}`) }}</p>
      <template v-if="service.id === 'OPDS'">
        <div v-for="path in ['/opds', '/opds/v2']" :key="path" class="flex gap-2">
          <code class="break-all select-all">{{ origin + path }}</code>
          <button type="button" class="underline shrink-0" @click="copy(origin + path, path)">
            {{ t(copied === path ? 'common.copied' : 'account.copyUrl') }}
          </button>
        </div>
      </template>
      <div v-if="keys[service.id]" class="p-3 rounded-[var(--radius-md)] bg-[var(--background)] space-y-2">
        <p>{{ t('readerKeys.once', { service: service.name }) }}</p>
        <div class="flex items-center gap-3">
          <code class="break-all select-all">{{ keys[service.id] }}</code>
          <button type="button" class="underline shrink-0" @click="copy(keys[service.id]!, service.id)">
            {{ t(copied === service.id ? 'common.copied' : 'common.copy') }}
          </button>
        </div>
        <details v-if="service.id === 'OPDS'" class="space-y-2">
          <summary class="cursor-pointer">{{ t('readerKeys.compat') }}</summary>
          <p class="text-[var(--warning-foreground)]">{{ t('readerKeys.warning') }}</p>
          <div v-for="path in ['/opds/', '/opds/v2/']" :key="path" class="flex items-center gap-2">
            <code class="break-all select-all">{{ origin + path + keys.OPDS }}</code>
            <button type="button" class="underline shrink-0" @click="copy(origin + path + keys.OPDS, path)">
              {{ t(copied === path ? 'common.copied' : 'account.copyUrl') }}
            </button>
          </div>
        </details>
      </div>
    </article>
    <ConfirmModal :open="pending !== null" :loading="busy" :danger="pending?.revoke"
      :title="t(pending?.revoke ? 'readerKeys.confirmRevoke' : 'readerKeys.confirmIssue', { service: pending?.service.name })"
      :message="t(pending?.revoke ? 'readerKeys.revokeHelp' : 'readerKeys.issueHelp', { service: pending?.service.name })"
      :confirm-label="t(pending?.revoke ? 'readerKeys.revoke' : 'readerKeys.issue')"
      @cancel="pending = null" @confirm="apply" />
  </section>
</template>
