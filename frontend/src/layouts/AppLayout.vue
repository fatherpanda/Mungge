<script setup lang="ts">
import { t } from '@/i18n'
import { formatAccessRating } from '@/utils/formatters'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useLibraryStore } from '@/stores/library'
import AppIcon from '@/components/AppIcon.vue'
import BrandLogo from '@/components/BrandLogo.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'
import { useFullscreen } from '@/composables/useFullscreen'
import { APP_DARK_THEME_COLOR, APP_LIGHT_THEME_COLOR, setThemeColorMeta } from '@/utils/themeColor'

const THEME_STORAGE_KEY = 'manhwa-cloud-theme'
const SIDEBAR_STORAGE_KEY = 'manhwa-cloud-sidebar-collapsed'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const libraryStore = useLibraryStore()

const mobileMenuOpen = ref(false)
const mobileDrawerRef = ref<HTMLElement | null>(null)
const isLightTheme = ref(false)
const {
  isFullscreen,
  isSupported: fullscreenSupported,
  toggleFullscreen,
} = useFullscreen()

useModalFocusTrap({
  containerRef: mobileDrawerRef,
  isOpen: mobileMenuOpen,
  onEscape: () => {
    mobileMenuOpen.value = false
  },
})
const sidebarCollapsed = ref(false)
const searchInputRef = ref<HTMLInputElement | null>(null)
const quickSmartFilters = computed(() =>
  libraryStore.smartFilters.filter((f) => f.pinned).slice(0, 5),
)

function applyTheme(light: boolean): void {
  isLightTheme.value = light
  if (typeof document !== 'undefined') {
    if (light) {
      document.documentElement.setAttribute('data-theme', 'light')
    } else {
      document.documentElement.removeAttribute('data-theme')
    }
    setThemeColorMeta(light ? APP_LIGHT_THEME_COLOR : APP_DARK_THEME_COLOR)
  }
  try {
    localStorage.setItem(THEME_STORAGE_KEY, light ? 'light' : 'dark')
  } catch {
    // 스토리지 접근 불가 환경 무시
  }
}

function toggleTheme(): void {
  applyTheme(!isLightTheme.value)
}

function toggleSidebar(): void {
  sidebarCollapsed.value = !sidebarCollapsed.value
  try {
    localStorage.setItem(SIDEBAR_STORAGE_KEY, sidebarCollapsed.value ? '1' : '0')
  } catch {
    // 스토리지 접근 불가 환경 무시
  }
}

function isActive(path: string): boolean {
  if (path === '/') return route.path === '/'
  return route.path.startsWith(path)
}

function isSmartFilterActive(smartFilterId: number): boolean {
  return route.path === '/library' && Number(route.query.smartFilterId) === smartFilterId
}

function handleSearchInput(event: Event): void {
  const target = event.target as HTMLInputElement
  libraryStore.setSearchQuery(target.value)
  if (route.path !== '/library' && target.value.trim().length > 0) {
    void router.push('/library')
  }
}

function selectLibrary(libraryId: number | null): void {
  libraryStore.setActiveLibrary(libraryId)
  mobileMenuOpen.value = false
  void router.push('/library')
}

function navigateTo(path: string): void {
  mobileMenuOpen.value = false
  void router.push(path)
}

async function handleLogout(): Promise<void> {
  await authStore.logout()
  await router.push('/login')
}

function handleGlobalKeydown(event: KeyboardEvent): void {
  if (event.key === '/' && !event.ctrlKey && !event.metaKey && !event.altKey) {
    const active = document.activeElement as HTMLElement | null
    const tag = active?.tagName
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || active?.isContentEditable) {
      return
    }
    if (searchInputRef.value) {
      event.preventDefault()
      searchInputRef.value.focus()
    }
  }
}

watch(
  () => authStore.isAuthenticated,
  (authenticated) => {
    if (authenticated) {
      void libraryStore.fetchSmartFilters().catch(() => {})
    } else {
      libraryStore.smartFilters = []
    }
  },
)

onMounted(() => {
  window.addEventListener('keydown', handleGlobalKeydown)
  try {
    const saved = localStorage.getItem(THEME_STORAGE_KEY)
    if (saved === 'light') {
      applyTheme(true)
    }
    if (localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1') {
      sidebarCollapsed.value = true
    }
  } catch {
    // 무시
  }
  if (libraryStore.libraries.length === 0) {
    void libraryStore.fetchLibraries().catch(() => {})
  }
  if (authStore.isAuthenticated) {
    void libraryStore.fetchSmartFilters().catch(() => {})
  }
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleGlobalKeydown)
})
</script>

<template>
  <div class="min-h-screen flex flex-col bg-[var(--background)] text-[var(--foreground)]">
    <a
      href="#main-content"
      class="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-[var(--z-toast)] focus:px-3 focus:py-2 focus:rounded-[var(--radius-sm)] focus:bg-[var(--primary)] focus:text-[var(--primary-foreground)] focus:text-[var(--text-xs)] focus:font-semibold"
    >
      {{ t('navigation.skipToMainContent') }}
    </a>

    <!-- Top Header -->
    <header
      class="sticky top-0 z-[var(--z-header)] pt-[env(safe-area-inset-top)] min-h-[calc(var(--header-height)+env(safe-area-inset-top))] pl-[max(1rem,env(safe-area-inset-left))] pr-[max(1rem,env(safe-area-inset-right))] flex items-center justify-between gap-3 bg-[var(--sidebar)] border-b border-[var(--border)]"
    >
      <div class="flex items-center gap-3 min-w-0 flex-1">
        <button
          type="button"
          class="md:hidden w-11 h-11 rounded-[var(--radius-sm)] border border-[var(--border)] inline-flex items-center justify-center text-[var(--foreground)] hover:bg-[var(--card)]"
          :title="t('navigation.openMenu')"
          :aria-label="t('navigation.openMenu')"
          :aria-expanded="mobileMenuOpen"
          @click="mobileMenuOpen = !mobileMenuOpen"
        >
          <AppIcon name="menu" :size="18" />
        </button>

        <RouterLink
          to="/"
          class="flex items-center text-[var(--foreground)] shrink-0"
          :aria-label="t('navigation.munggeHome')"
        >
          <BrandLogo :size="28" show-wordmark wordmark-size="md" />
        </RouterLink>

        <div class="hidden sm:flex items-center flex-1 max-w-md ml-3 relative">
          <input
            ref="searchInputRef"
            type="search"
            :value="libraryStore.searchQuery"
            :placeholder="t('navigation.searchPlaceholder')"
            :aria-label="t('navigation.searchLabel')"
            class="w-full h-8 pl-3 pr-8 rounded-[var(--radius-sm)] bg-[var(--card)] border border-[var(--border)] text-[var(--text-xs)] text-[var(--foreground)] placeholder-[var(--placeholder)] focus:border-[var(--primary)]"
            @input="handleSearchInput"
          />
          <kbd
            aria-hidden="true"
            class="pointer-events-none absolute right-2 px-1.5 py-0.5 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--bg-subtle)] text-[var(--text-2xs)] text-[var(--muted-foreground)] font-mono-code leading-none"
          >
            /
          </kbd>
        </div>
      </div>

      <div class="flex items-center gap-2 shrink-0 text-[var(--text-xs)]">
        <RouterLink
          v-if="authStore.isAuthenticated"
          to="/settings"
          :title="t('common.settings')"
          :aria-label="t('common.settings')"
          class="inline-flex items-center justify-center gap-1.5 min-w-11 h-11 sm:min-w-0 sm:h-8 px-2.5 rounded-[var(--radius-sm)] border transition-colors"
          :class="
            isActive('/settings')
              ? 'bg-[var(--primary)] border-[var(--primary)] text-[var(--primary-foreground)] font-medium'
              : 'bg-[var(--card)] border-[var(--border)] text-[var(--muted-foreground)] hover:bg-[var(--card-hover)] hover:text-[var(--foreground)]'
          "
        >
          <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4 shrink-0">
            <path
              fill-rule="evenodd"
              d="M7.84 1.804A1 1 0 018.82 1h2.36a1 1 0 01.98.804l.331 1.652a6.993 6.993 0 011.929 1.115l1.598-.54a1 1 0 011.186.447l1.18 2.044a1 1 0 01-.205 1.251l-1.267 1.113a7.047 7.047 0 010 2.228l1.267 1.113a1 1 0 01.206 1.25l-1.18 2.045a1 1 0 01-1.187.447l-1.598-.54a6.993 6.993 0 01-1.929 1.115l-.331 1.652a1 1 0 01-.98.804H8.82a1 1 0 01-.98-.804l-.331-1.652a6.993 6.993 0 01-1.929-1.115l-1.598.54a1 1 0 01-1.186-.447l-1.18-2.044a1 1 0 01.205-1.251l1.267-1.114a7.05 7.05 0 010-2.227L1.821 7.773a1 1 0 01-.206-1.25l1.18-2.045a1 1 0 011.187-.447l1.598.54A6.993 6.993 0 017.51 3.456l.33-1.652zM10 13a3 3 0 100-6 3 3 0 000 6z"
              clip-rule="evenodd"
            />
          </svg>
          <span class="hidden sm:inline">{{ t('common.settings') }}</span>
        </RouterLink>

        <button
          v-if="fullscreenSupported"
          type="button"
          class="w-11 h-11 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
          :title="isFullscreen ? t('navigation.exitFullscreen') : t('navigation.enterFullscreen')"
          :aria-label="isFullscreen ? t('navigation.exitFullscreen') : t('navigation.enterFullscreen')"
          :aria-pressed="isFullscreen"
          @click="toggleFullscreen"
        >
          <AppIcon :name="isFullscreen ? 'minimize' : 'maximize'" :size="15" />
        </button>

        <button
          type="button"
          class="w-11 h-11 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
          :title="isLightTheme ? t('navigation.switchToDarkTheme') : t('navigation.switchToLightTheme')"
          :aria-label="isLightTheme ? t('navigation.switchToDarkTheme') : t('navigation.switchToLightTheme')"
          @click="toggleTheme"
        >
          <AppIcon :name="isLightTheme ? 'moon' : 'sun'" :size="15" />
        </button>

        <button
          v-if="authStore.isAuthenticated"
          type="button"
          class="w-11 h-11 sm:w-8 sm:h-8 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center"
          :title="t('navigation.logOut')"
          :aria-label="t('navigation.logOut')"
          @click="handleLogout"
        >
          <AppIcon name="logout" :size="15" />
        </button>
      </div>
    </header>

    <!-- Main Shell -->
    <div class="flex-1 flex min-w-0 relative">
      <!-- Desktop Sidebar -->
      <aside
        class="hidden md:flex md:flex-col shrink-0 bg-[var(--sidebar)] border-r border-[var(--border)] gap-4 transition-[width] duration-200"
        :class="sidebarCollapsed ? 'w-16 p-2' : 'w-[var(--sidebar-width)] p-3'"
      >
        <div
          class="flex items-center"
          :class="sidebarCollapsed ? 'justify-center' : 'justify-end px-1'"
        >
          <button
            type="button"
            class="w-7 h-7 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--card)] hover:bg-[var(--card-hover)] text-[var(--muted-foreground)] hover:text-[var(--foreground)] inline-flex items-center justify-center transition-colors"
            :title="sidebarCollapsed ? t('navigation.expandSidebar') : t('navigation.collapseSidebar')"
            :aria-label="sidebarCollapsed ? t('navigation.expandSidebar') : t('navigation.collapseSidebar')"
            :aria-expanded="!sidebarCollapsed"
            @click="toggleSidebar"
          >
            <svg
              xmlns="http://www.w3.org/2000/svg"
              viewBox="0 0 20 20"
              fill="currentColor"
              class="w-4 h-4 transition-transform duration-200"
              :class="sidebarCollapsed ? 'rotate-180' : ''"
            >
              <path
                fill-rule="evenodd"
                d="M12.79 5.23a.75.75 0 01-.02 1.06L8.832 10l3.938 3.71a.75.75 0 11-1.04 1.08l-4.5-4.25a.75.75 0 010-1.08l4.5-4.25a.75.75 0 011.06.02z"
                clip-rule="evenodd"
              />
            </svg>
          </button>
        </div>

        <nav class="space-y-1 text-[var(--text-xs)]">
          <RouterLink
            to="/"
            :title="sidebarCollapsed ? t('navigation.dashboard') : undefined"
            :aria-label="t('navigation.dashboard')"
            class="flex items-center gap-2.5 px-2.5 py-2 rounded-[var(--radius-sm)] font-medium transition-colors"
            :class="[
              sidebarCollapsed ? 'justify-center px-0' : 'justify-between',
              isActive('/')
                ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
                : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]',
            ]"
          >
            <span class="flex items-center gap-2.5 min-w-0">
              <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4 shrink-0">
                <path
                  fill-rule="evenodd"
                  d="M9.293 2.293a1 1 0 011.414 0l7 7A1 1 0 0117 11h-1v6a1 1 0 01-1 1h-2a1 1 0 01-1-1v-3a1 1 0 00-1-1H9a1 1 0 00-1 1v3a1 1 0 01-1 1H5a1 1 0 01-1-1v-6H3a1 1 0 01-.707-1.707l7-7z"
                  clip-rule="evenodd"
                />
              </svg>
              <span v-if="!sidebarCollapsed" class="truncate">{{ t('navigation.dashboard') }}</span>
            </span>
          </RouterLink>
          <button
            type="button"
            :title="sidebarCollapsed ? t('navigation.allTitles') : undefined"
            :aria-label="t('navigation.allTitles')"
            class="w-full text-left flex items-center gap-2.5 px-2.5 py-2 rounded-[var(--radius-sm)] font-medium transition-colors"
            :class="[
              sidebarCollapsed ? 'justify-center px-0' : '',
              isActive('/library') && libraryStore.activeLibraryId === null && !route.query.smartFilterId
                ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
                : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]',
            ]"
            @click="selectLibrary(null)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4 shrink-0">
              <path d="M2 4.25A2.25 2.25 0 014.25 2h2.5A2.25 2.25 0 019 4.25v2.5A2.25 2.25 0 016.75 9h-2.5A2.25 2.25 0 012 6.75v-2.5zM2 13.25A2.25 2.25 0 014.25 11h2.5A2.25 2.25 0 019 13.25v2.5A2.25 2.25 0 016.75 18h-2.5A2.25 2.25 0 012 15.75v-2.5zM11 4.25A2.25 2.25 0 0113.25 2h2.5A2.25 2.25 0 0118 4.25v2.5A2.25 2.25 0 0115.75 9h-2.5A2.25 2.25 0 0111 6.75v-2.5zM11 13.25A2.25 2.25 0 0113.25 11h2.5A2.25 2.25 0 0118 13.25v2.5A2.25 2.25 0 0115.75 18h-2.5A2.25 2.25 0 0111 15.75v-2.5z" />
            </svg>
            <span v-if="!sidebarCollapsed" class="truncate">{{ t('navigation.allTitles') }}</span>
          </button>
          <RouterLink
            to="/collections"
            :title="sidebarCollapsed ? t('common.collections') : undefined"
            :aria-label="t('common.collections')"
            class="flex items-center gap-2.5 px-2.5 py-2 rounded-[var(--radius-sm)] font-medium transition-colors"
            :class="[
              sidebarCollapsed ? 'justify-center px-0' : '',
              isActive('/collections')
                ? 'bg-[var(--primary)] text-[var(--primary-foreground)]'
                : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]',
            ]"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4 shrink-0">
              <path d="M5 4a2 2 0 012-2h6a2 2 0 012 2v14l-5-2.5L5 18V4z" />
            </svg>
            <span v-if="!sidebarCollapsed" class="truncate">{{ t('common.collections') }}</span>
          </RouterLink>
        </nav>

        <nav class="space-y-1 text-[var(--text-xs)]">
          <div
            v-if="!sidebarCollapsed"
            class="px-2.5 pb-1 text-[var(--muted-foreground)] font-semibold uppercase tracking-wider text-[var(--text-2xs)]"
          >
            {{ t('common.libraries') }}
          </div>
          <div v-else class="border-t border-[var(--border)] my-1" />
          <template v-if="libraryStore.libraries.length > 0">
            <button
              v-for="lib in libraryStore.libraries"
              :key="lib.id"
              type="button"
              :title="sidebarCollapsed ? lib.name : undefined"
              :aria-label="lib.name"
              class="w-full text-left px-2.5 py-2 rounded-[var(--radius-sm)] flex items-center transition-colors"
              :class="[
                sidebarCollapsed ? 'justify-center px-0' : 'justify-between',
                isActive('/library') && libraryStore.activeLibraryId === lib.id && !route.query.smartFilterId
                  ? 'bg-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                  : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]',
              ]"
              @click="selectLibrary(lib.id)"
            >
              <span v-if="sidebarCollapsed" class="w-6 h-6 rounded-[var(--radius-sm)] border border-current/25 inline-flex items-center justify-center text-[var(--text-2xs)] font-semibold uppercase">
                {{ lib.name.slice(0, 1) }}
              </span>
              <template v-else>
                <span class="truncate">{{ lib.name }}</span>
                <span v-if="lib.seriesCount !== undefined" class="tabular-nums text-[var(--text-2xs)]">
                  {{ lib.seriesCount }}
                </span>
              </template>
            </button>
          </template>
          <p v-else-if="!sidebarCollapsed" class="px-2.5 py-1.5 text-[var(--text-2xs)] text-[var(--muted-foreground)]">
            {{ authStore.isAdmin ? t('navigation.addALibraryInSettings') : t('navigation.noLibrariesToDisplay') }}
          </p>
        </nav>

        <nav v-if="!sidebarCollapsed" class="space-y-1 text-[var(--text-xs)]">
          <div class="flex items-center justify-between px-2.5 pb-1">
            <span class="text-[var(--muted-foreground)] font-semibold uppercase tracking-wider text-[var(--text-2xs)]">
              {{ t('common.smartFilters') }}
            </span>
            <RouterLink
              to="/collections?tab=smartFilters"
              class="text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)]"
            >
              {{ t('navigation.manage') }}
            </RouterLink>
          </div>
          <template v-if="quickSmartFilters.length > 0">
            <RouterLink
              v-for="sf in quickSmartFilters"
              :key="sf.id"
              :to="`/library?smartFilterId=${sf.id}`"
              class="flex items-center justify-between px-2.5 py-1.5 rounded-[var(--radius-sm)] transition-colors"
              :class="
                isSmartFilterActive(sf.id)
                  ? 'bg-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                  : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]'
              "
            >
              <span class="truncate">{{ sf.name }}</span>
            </RouterLink>
          </template>
          <RouterLink
            v-else
            to="/library"
            class="block px-2.5 py-1.5 text-[var(--text-2xs)] text-[var(--muted-foreground)] hover:text-[var(--link)] transition-colors"
          >
            {{ t('navigation.createAFilterInTheLibrary') }}
          </RouterLink>
        </nav>

        <nav class="space-y-1 text-[var(--text-xs)]">
          <div
            v-if="!sidebarCollapsed"
            class="px-2.5 pb-1 text-[var(--muted-foreground)] font-semibold uppercase tracking-wider text-[var(--text-2xs)]"
          >
            {{ t('navigation.quickFilters') }}
          </div>
          <div v-else class="border-t border-[var(--border)] my-1" />
          <button
            type="button"
            :title="sidebarCollapsed ? t('navigation.cachedLocally') : undefined"
            :aria-label="t('navigation.cachedLocally')"
            class="w-full text-left px-2.5 py-1.5 rounded-[var(--radius-sm)] text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)] flex items-center gap-2"
            :class="sidebarCollapsed ? 'justify-center px-0 py-2' : ''"
            @click="
              () => {
                libraryStore.cacheOnly = true
                selectLibrary(null)
              }
            "
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 20" fill="currentColor" class="w-4 h-4 shrink-0">
              <path d="M10.75 2.75a.75.75 0 00-1.5 0v8.614L6.295 8.235a.75.75 0 10-1.09 1.03l4.25 4.5a.75.75 0 001.09 0l4.25-4.5a.75.75 0 00-1.09-1.03l-2.955 3.129V2.75z" />
              <path d="M3.5 12.75a.75.75 0 00-1.5 0v2.5A2.75 2.75 0 004.75 18h10.5A2.75 2.75 0 0018 15.25v-2.5a.75.75 0 00-1.5 0v2.5c0 .69-.56 1.25-1.25 1.25H4.75c-.69 0-1.25-.56-1.25-1.25v-2.5z" />
            </svg>
            <span v-if="!sidebarCollapsed" class="truncate">{{ t('navigation.cachedLocally') }}</span>
          </button>
        </nav>

        <div
          v-if="!sidebarCollapsed"
          class="mt-auto pt-3 border-t border-[var(--border)] text-[var(--text-xs)]"
        >
          <div class="px-2.5 pt-1 text-[var(--text-2xs)] text-[var(--muted-foreground)] truncate">
            {{ t('navigation.userLabel') }}
            <strong class="text-[var(--foreground)]">
              {{ authStore.user?.username ?? t('navigation.guest') }}
            </strong>
            <span v-if="authStore.user"> ({{ formatAccessRating(authStore.user.maxAgeRating) }})</span>
          </div>
        </div>
      </aside>

      <!-- Mobile Sidebar Drawer -->
      <div
        v-if="mobileMenuOpen"
        role="dialog"
        aria-modal="true"
        :aria-label="t('navigation.mobileNavigation')"
        class="fixed inset-0 z-[var(--z-drawer)] md:hidden"
      >
        <div
          class="absolute inset-0 bg-[var(--overlay-backdrop)]"
          aria-hidden="true"
          @click="mobileMenuOpen = false"
        />
        <div
          ref="mobileDrawerRef"
          class="relative w-60 max-w-[80vw] h-full overflow-y-auto bg-[var(--sidebar)] border-r border-[var(--border)] shadow-[var(--shadow-modal)] pt-[max(1rem,env(safe-area-inset-top))] pb-[max(1rem,env(safe-area-inset-bottom))] pl-[max(1rem,env(safe-area-inset-left))] pr-4 space-y-4 text-[var(--text-xs)]"
        >
          <div class="flex items-center justify-between pb-2 border-b border-[var(--border)]">
            <BrandLogo :size="24" show-wordmark wordmark-size="sm" />
            <button
              type="button"
              class="w-11 h-11 rounded-[var(--radius-sm)] border border-[var(--border)] inline-flex items-center justify-center"
              :title="t('common.close')"
              :aria-label="t('common.close')"
              @click="mobileMenuOpen = false"
            >
              <AppIcon name="close" :size="16" />
            </button>
          </div>
          <div class="space-y-1">
            <button
              type="button"
              class="w-full min-h-11 text-left px-2.5 py-2.5 rounded-[var(--radius-sm)] hover:bg-[var(--card)]"
              @click="navigateTo('/')"
            >
              {{ t('navigation.dashboard') }}
            </button>
            <button
              type="button"
              class="w-full min-h-11 text-left px-2.5 py-2.5 rounded-[var(--radius-sm)] hover:bg-[var(--card)]"
              @click="selectLibrary(null)"
            >
              {{ t('navigation.allTitles') }}
            </button>
            <button
              type="button"
              class="w-full min-h-11 text-left px-2.5 py-2.5 rounded-[var(--radius-sm)] hover:bg-[var(--card)]"
              @click="navigateTo('/collections')"
            >
              {{ t('common.collections') }}
            </button>
            <button
              v-for="lib in libraryStore.libraries"
              :key="lib.id"
              type="button"
              class="w-full min-h-11 text-left px-2.5 py-2.5 rounded-[var(--radius-sm)] text-[var(--muted-foreground)] hover:bg-[var(--card)]"
              @click="selectLibrary(lib.id)"
            >
              {{ lib.name }}
            </button>
            <div class="pt-3 border-t border-[var(--border)] space-y-1">
              <div class="flex items-center justify-between px-2.5 pb-1">
                <span class="text-[var(--muted-foreground)] font-semibold uppercase tracking-wider text-[var(--text-2xs)]">
                  {{ t('common.smartFilters') }}
                </span>
                <button
                  type="button"
                  class="min-h-8 px-1.5 text-[var(--text-2xs)] text-[var(--link)] hover:text-[var(--link-hover)]"
                  @click="navigateTo('/collections?tab=smartFilters')"
                >
                  {{ t('navigation.manage') }}
                </button>
              </div>
              <template v-if="quickSmartFilters.length > 0">
                <button
                  v-for="sf in quickSmartFilters"
                  :key="sf.id"
                  type="button"
                  class="w-full min-h-11 text-left px-2.5 py-2 rounded-[var(--radius-sm)] truncate"
                  :class="
                    isSmartFilterActive(sf.id)
                      ? 'bg-[var(--primary)] text-[var(--primary-foreground)] font-medium'
                      : 'text-[var(--muted-foreground)] hover:bg-[var(--card)] hover:text-[var(--foreground)]'
                  "
                  @click="navigateTo(`/library?smartFilterId=${sf.id}`)"
                >
                  {{ sf.name }}
                </button>
              </template>
              <button
                v-else
                type="button"
                class="w-full min-h-11 text-left px-2.5 py-2 text-[var(--text-2xs)] text-[var(--muted-foreground)] hover:text-[var(--link)]"
                @click="navigateTo('/library')"
              >
                {{ t('navigation.createAFilterInTheLibrary') }}
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- Main Content -->
      <main id="main-content" tabindex="-1" class="flex-1 min-w-0 p-4 sm:p-6 pb-[max(1rem,env(safe-area-inset-bottom))] max-w-[1920px] mx-auto w-full">
        <RouterView />
      </main>
    </div>
  </div>
</template>
