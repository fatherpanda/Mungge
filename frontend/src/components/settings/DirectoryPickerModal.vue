<script setup lang="ts">
import { t } from '@/i18n'
import { computed, ref, watch } from 'vue'
import { browseDirectories } from '@/api/admin'
import type { DirectoryEntry } from '@/types/models'
import AppIcon from '@/components/AppIcon.vue'
import { useModalFocusTrap } from '@/composables/useModalFocusTrap'

const props = defineProps<{
  open: boolean
  initialPath?: string | null
}>()

const emit = defineEmits<{
  close: []
  select: [path: string]
}>()

const currentPath = ref('')
const parentPath = ref<string | null>(null)
const rootPath = ref('/')
const directories = ref<DirectoryEntry[]>([])
const loading = ref(false)
const errorMessage = ref<string | null>(null)

interface BreadcrumbSegment {
  label: string
  path: string
}

const breadcrumbs = computed<BreadcrumbSegment[]>(() => {
  const current = currentPath.value
  const root = rootPath.value || '/'
  if (!current) return []

  const normalizedRoot = root.endsWith('/') && root.length > 1 ? root.slice(0, -1) : root
  const normalizedCurrent = current.endsWith('/') && current.length > 1 ? current.slice(0, -1) : current

  const segments: BreadcrumbSegment[] = [{ label: normalizedRoot, path: normalizedRoot }]
  if (normalizedCurrent === normalizedRoot) {
    return segments
  }

  const relative = normalizedCurrent.startsWith(normalizedRoot)
    ? normalizedCurrent.slice(normalizedRoot.length).replace(/^\/+/, '')
    : normalizedCurrent.replace(/^\/+/, '')

  if (!relative) return segments

  let acc = normalizedRoot === '/' ? '' : normalizedRoot
  for (const part of relative.split('/').filter(Boolean)) {
    acc = `${acc}/${part}`
    segments.push({ label: part, path: acc })
  }
  return segments
})

async function loadDirectory(targetPath?: string, allowFallback = false): Promise<void> {
  loading.value = true
  errorMessage.value = null
  try {
    const res = await browseDirectories(targetPath || undefined)
    currentPath.value = res.currentPath
    parentPath.value = res.parentPath
    rootPath.value = res.rootPath
    directories.value = res.directories
  } catch {
    if (allowFallback && targetPath) {
      await loadDirectory(undefined, false)
      return
    }
    errorMessage.value = t('directoryPicker.couldNotLoadFolders')
  } finally {
    loading.value = false
  }
}

function handleSelectCurrent(): void {
  if (!currentPath.value) return
  emit('select', currentPath.value)
  emit('close')
}

const dialogRef = ref<HTMLElement | null>(null)

useModalFocusTrap({
  containerRef: dialogRef,
  isOpen: () => props.open,
  onEscape: () => emit('close'),
})

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      const initial = props.initialPath?.trim() || undefined
      void loadDirectory(initial, Boolean(initial))
    }
  },
  { immediate: true },
)
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open"
      role="dialog"
      aria-modal="true"
      aria-labelledby="directory-picker-title"
      class="fixed inset-0 z-[var(--z-modal)] flex items-center justify-center p-4"
    >
      <div
        class="absolute inset-0 bg-[var(--overlay-backdrop)]"
        aria-hidden="true"
        @click="emit('close')"
      />

      <div
        ref="dialogRef"
        class="relative w-full max-w-[var(--modal-max-width)] rounded-[var(--radius-lg)] bg-[var(--card)] border border-[var(--border)] shadow-[var(--shadow-modal)] p-5 space-y-3.5 text-[var(--text-xs)] text-[var(--foreground)]"
      >
        <!-- Header -->
        <div class="flex items-start justify-between gap-3 pb-2.5 border-b border-[var(--border)]">
          <div class="min-w-0">
            <h3 id="directory-picker-title" class="text-[var(--text-sm)] font-semibold">
              {{ t('directoryPicker.selectAFolderOnTheNas') }}
            </h3>
            <p class="text-[var(--text-2xs)] text-[var(--muted-foreground)] mt-0.5">
              {{ t('directoryPicker.selectAServerDirectoryToWatch') }}
            </p>
          </div>
          <button
            type="button"
            class="px-2.5 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)] shrink-0"
            @click="emit('close')"
          >
            {{ t('common.close') }}
          </button>
        </div>

        <!-- Breadcrumb / Current Path -->
        <div class="p-2 rounded-[var(--radius-sm)] bg-[var(--background)] border border-[var(--border)] space-y-1">
          <div class="flex flex-wrap items-center gap-1 font-mono-code text-[var(--text-2xs)]">
            <template v-for="(seg, idx) in breadcrumbs" :key="seg.path">
              <span v-if="idx > 0" class="text-[var(--muted-foreground)]">/</span>
              <button
                type="button"
                class="px-1.5 py-0.5 rounded-[var(--radius-sm)] hover:bg-[var(--card-hover)] transition-colors"
                :class="
                  idx === breadcrumbs.length - 1
                    ? 'font-semibold text-[var(--foreground)] bg-[var(--bg-subtle)]'
                    : 'text-[var(--muted-foreground)]'
                "
                @click="loadDirectory(seg.path)"
              >
                {{ seg.label }}
              </button>
            </template>
            <span v-if="breadcrumbs.length === 0" class="text-[var(--muted-foreground)]">
              {{ t('directoryPicker.loadingPath') }}
            </span>
          </div>
        </div>

        <!-- Error -->
        <div
          v-if="errorMessage"
          class="p-2.5 rounded-[var(--radius-sm)] border border-[var(--danger-border)] bg-[var(--danger-subtle)] text-[var(--danger-foreground)] flex items-center justify-between gap-2"
        >
          <span>{{ errorMessage }}</span>
          <button
            type="button"
            class="px-2 py-1 rounded-[var(--radius-sm)] border border-[var(--border)] bg-[var(--background)] text-[var(--foreground)] shrink-0"
            @click="loadDirectory()"
          >
            {{ t('directoryPicker.goToRoot') }}
          </button>
        </div>

        <!-- Directory List -->
        <div class="h-64 overflow-y-auto rounded-[var(--radius-md)] border border-[var(--border)] bg-[var(--background)] divide-y divide-[var(--card-border)]">
          <div
            v-if="loading"
            class="h-full flex items-center justify-center text-[var(--muted-foreground)]"
          >
            {{ t('directoryPicker.loadingFolders') }}
          </div>

          <template v-else>
            <!-- Parent Directory (..) -->
            <button
              v-if="parentPath !== null"
              type="button"
              class="w-full px-3 py-2 flex items-center gap-2 text-left hover:bg-[var(--card-hover)] transition-colors font-mono-code"
              @click="loadDirectory(parentPath)"
            >
              <AppIcon name="folder" :size="15" class="text-[var(--muted-foreground)]" />
              <span class="font-medium">..</span>
              <span class="text-[var(--text-2xs)] text-[var(--muted-foreground)]">{{ t('directoryPicker.parentFolder') }}</span>
            </button>

            <!-- Subdirectories -->
            <button
              v-for="dir in directories"
              :key="dir.path"
              type="button"
              class="w-full px-3 py-2 flex items-center justify-between gap-2 text-left hover:bg-[var(--card-hover)] transition-colors"
              @click="loadDirectory(dir.path)"
            >
              <span class="flex items-center gap-2 min-w-0">
                <AppIcon name="folder" :size="15" class="text-[var(--muted-foreground)]" />
                <span class="font-mono-code truncate">{{ dir.name }}</span>
              </span>
              <AppIcon name="chevron-right" :size="14" class="text-[var(--muted-foreground)]" />
            </button>

            <div
              v-if="directories.length === 0 && parentPath === null"
              class="h-full flex items-center justify-center text-[var(--muted-foreground)]"
            >
              {{ t('directoryPicker.noFoldersToDisplay') }}
            </div>
            <div
              v-else-if="directories.length === 0"
              class="px-3 py-6 text-center text-[var(--muted-foreground)]"
            >
              {{ t('directoryPicker.noSubfolders') }}
            </div>
          </template>
        </div>

        <!-- Footer -->
        <div class="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-[var(--border)]">
          <div class="min-w-0 flex-1 font-mono-code text-[var(--text-2xs)] text-[var(--muted-foreground)] truncate">
            {{ t('directoryPicker.selectedPath') }} <span class="text-[var(--foreground)]">{{ currentPath || '-' }}</span>
          </div>
          <div class="flex items-center gap-2 shrink-0">
            <button
              type="button"
              class="px-3 py-1.5 rounded-[var(--radius-sm)] border border-[var(--border)] hover:bg-[var(--background)]"
              @click="emit('close')"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="button"
              :disabled="!currentPath || loading"
              class="px-4 py-1.5 rounded-[var(--radius-sm)] bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--primary-foreground)] font-semibold disabled:opacity-50"
              @click="handleSelectCurrent"
            >
              {{ t('directoryPicker.selectThisFolder') }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
