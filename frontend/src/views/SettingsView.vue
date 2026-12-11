<script setup lang="ts">
import { t } from '@/i18n'
import { computed, watch, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import SettingsAccountTab from '@/components/settings/SettingsAccountTab.vue'
import SettingsLibrariesTab from '@/components/settings/SettingsLibrariesTab.vue'
import SettingsUsersTab from '@/components/settings/SettingsUsersTab.vue'
import SettingsCloudTab from '@/components/settings/SettingsCloudTab.vue'
import SettingsBackupTab from '@/components/settings/SettingsBackupTab.vue'
import LanguageSelect from '@/components/LanguageSelect.vue'

type SettingsTab = 'account' | 'libraries' | 'users' | 'cloud' | 'backup'

const VALID_TABS: SettingsTab[] = ['account', 'libraries', 'users', 'cloud', 'backup']

const tabs: { id: SettingsTab; labelKey: string; adminOnly?: boolean }[] = [
  { id: 'account', labelKey: 'settings.accountOpds' },
  { id: 'libraries', labelKey: 'common.libraries', adminOnly: true },
  { id: 'users', labelKey: 'settings.usersPermissions', adminOnly: true },
  { id: 'cloud', labelKey: 'settings.googleDriveCache', adminOnly: true },
  { id: 'backup', labelKey: 'settings.backupsJobs', adminOnly: true },
]

const authStore = useAuthStore()
const route = useRoute()
const router = useRouter()

const visibleTabs = computed(() =>
  authStore.isAdmin ? tabs : tabs.filter((t) => !t.adminOnly),
)

function parseTab(raw: unknown): SettingsTab {
  if (typeof raw === 'string' && VALID_TABS.includes(raw as SettingsTab)) {
    const candidate = raw as SettingsTab
    if (candidate === 'account' || authStore.isAdmin) {
      return candidate
    }
  }
  return 'account'
}

const activeTab = ref<SettingsTab>(parseTab(route.query.tab))

watch(
  [() => route.query.tab, () => authStore.isAdmin],
  ([next]) => {
    activeTab.value = parseTab(next)
  },
)

function selectTab(tab: SettingsTab): void {
  const safeTab = tab === 'account' || authStore.isAdmin ? tab : 'account'
  activeTab.value = safeTab
  void router.replace({ path: '/settings', query: { tab: safeTab } })
}

const activeComponent = computed(() => {
  switch (activeTab.value) {
    case 'libraries':
      return SettingsLibrariesTab
    case 'users':
      return SettingsUsersTab
    case 'cloud':
      return SettingsCloudTab
    case 'backup':
      return SettingsBackupTab
    default:
      return SettingsAccountTab
  }
})
</script>

<template>
  <section class="space-y-5">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h1 class="text-[var(--text-base)] font-semibold">{{ t('common.settings') }}</h1>
      <LanguageSelect />
    </div>

    <div
      role="tablist"
      :aria-label="t('settings.settingsSections')"
      class="flex overflow-x-auto whitespace-nowrap gap-1.5 pb-2 border-b border-[var(--border)] no-scrollbar"
    >
      <button
        v-for="tab in visibleTabs"
        :key="tab.id"
        :id="`settings-tab-${tab.id}`"
        type="button"
        role="tab"
        :aria-selected="activeTab === tab.id"
        :aria-controls="`settings-panel-${tab.id}`"
        class="px-3 py-1.5 rounded-[var(--radius-sm)] text-[var(--text-xs)] font-medium transition-colors shrink-0"
        :class="
          activeTab === tab.id
            ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
            : 'bg-[var(--card)] border border-[var(--border)] text-[var(--muted-foreground)] hover:text-[var(--foreground)]'
        "
        @click="selectTab(tab.id)"
      >
        {{ t(tab.labelKey) }}
      </button>
    </div>

    <div
      :id="`settings-panel-${activeTab}`"
      role="tabpanel"
      :aria-labelledby="`settings-tab-${activeTab}`"
    >
      <component :is="activeComponent" />
    </div>
  </section>
</template>
