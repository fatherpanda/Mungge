<script setup lang="ts">
import { computed, watch, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import SettingsAccountTab from '@/components/settings/SettingsAccountTab.vue'
import SettingsLibrariesTab from '@/components/settings/SettingsLibrariesTab.vue'
import SettingsUsersTab from '@/components/settings/SettingsUsersTab.vue'
import SettingsCloudTab from '@/components/settings/SettingsCloudTab.vue'
import SettingsBackupTab from '@/components/settings/SettingsBackupTab.vue'

type SettingsTab = 'account' | 'libraries' | 'users' | 'cloud' | 'backup'

const VALID_TABS: SettingsTab[] = ['account', 'libraries', 'users', 'cloud', 'backup']

const tabs: { id: SettingsTab; label: string; adminOnly?: boolean }[] = [
  { id: 'account', label: '계정 · OPDS' },
  { id: 'libraries', label: '라이브러리', adminOnly: true },
  { id: 'users', label: '사용자 · 권한', adminOnly: true },
  { id: 'cloud', label: 'Google Drive · 캐시', adminOnly: true },
  { id: 'backup', label: '백업 · 작업', adminOnly: true },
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
    <h1 class="text-[var(--text-base)] font-semibold">설정</h1>

    <div
      role="tablist"
      aria-label="설정 섹션"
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
        {{ tab.label }}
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
