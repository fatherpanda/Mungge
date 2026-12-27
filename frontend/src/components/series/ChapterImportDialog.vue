<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { t } from '@/i18n'
import {
  analyzeChapterImport,
  cancelChapterImport,
  commitChapterImport,
  previewChapterImports,
  stageChapterImport,
  type ChapterImportJob,
  type ImportAction,
} from '@/api/chapterImports'
import type { Chapter, Volume } from '@/types/models'
import { extractApiErrorMessage } from '@/utils/error'

const props = defineProps<{
  seriesId: number
  title: string
  volumes: Volume[]
  chapters: Chapter[]
  action: ImportAction
  chapter?: Chapter
  initialFiles?: File[]
  initialVolume?: number
}>()
const emit = defineEmits<{ close: []; registered: [] }>()

const accepted = '.zip,.cbz,.rar,.cbr,.7z,.cb7'
const extension = /\.(?:zip|cbz|rar|cbr|7z|cb7)$/i
type Row = {
  id: string
  file: File
  filename: string
  autoFilename: boolean
  volume: number
  chapter: number
  progress: number
  job?: ChapterImportJob
  state: 'pending' | 'uploading' | 'analyzing' | 'moving' | 'done'
  error?: string
}
const rows = ref<Row[]>([])
const dialog = ref<HTMLDialogElement>()
const fileInput = ref<HTMLInputElement>()
const phase = ref<'upload' | 'analyze' | 'review'>('upload')
const busy = ref(false)
const error = ref('')
const commonVolume = ref<number | ''>(props.initialVolume ?? '')
const startNumber = ref<number | ''>('')
const confirmReset = ref(false)
const finished = computed(() => rows.value.length > 0 && rows.value.every((row) => row.state === 'done'))
const resetRequired = computed(() => props.action === 'REPLACE' && rows.value.some((row) =>
  row.job?.status === 'READY' && row.job.impact &&
  row.job.impact.archivedPositions + row.job.impact.archivedBookmarks > 0))
const completedUploads = computed(() => rows.value.filter(row => row.job !== undefined).length)
const titleKey = computed(() => props.action === 'ADD' ? 'imports.add' : props.action === 'RELINK'
  ? 'imports.relink' : 'imports.replace')
const slots = computed(() => {
  const byVolume = new Map(props.volumes.map(volume => [volume.id, volume.volumeNumber]))
  return new Set(props.chapters.map(chapter => slot(byVolume.get(chapter.volumeId) ?? 0, chapter.chapterNumber)))
})

function slot(volume: number, chapter: number): string {
  return `${volume}:${chapter}`
}

function uuid(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6]! & 15) | 64
  bytes[8] = (bytes[8]! & 63) | 128
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

function proposedName(file: File, volume: number, chapter: number): string {
  const title = props.title.replace(/[/\\:*?"<>|\u0000-\u001f]/g, ' ').trim()
  const number = volume > 0 ? `${volume}권${chapter !== volume ? ` ${chapter}화` : ''}` : `${chapter}화`
  return `${title} ${number}${file.name.match(extension)?.[0] ?? ''}`
}

function conflict(row: Row): boolean {
  if (props.action !== 'ADD' || row.state === 'done') return false
  const key = slot(row.volume, row.chapter)
  return slots.value.has(key) || rows.value.some(other => other.id !== row.id && slot(other.volume, other.chapter) === key)
}

async function select(files: File[]): Promise<void> {
  const valid = files.filter(file => extension.test(file.name))
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' }))
  error.value = valid.length !== files.length ? t('imports.unsupported') : ''
  if (!valid.length) return
  if (props.action !== 'ADD' && valid.length !== 1) {
    error.value = t('imports.oneArchive')
    return
  }
  busy.value = true
  try {
    await clearJobs()
    const suggestions = props.action === 'ADD' ? await previewChapterImports(props.seriesId, valid.map(file => file.name)) : []
    const reserved = new Set(slots.value)
    const suggested = valid.map((file, i) => {
      const hint = suggestions[i]
      return { file, volume: props.initialVolume ?? hint?.volumeNumber ?? 0, chapter: hint?.chapterNumber ?? null }
    })
    for (const item of suggested) {
      if (item.chapter !== null) reserved.add(slot(item.volume, item.chapter))
    }
    rows.value = suggested.map(({ file, volume, chapter }) => {
      if (chapter === null) {
        const previous = props.chapters.filter(ch => (props.volumes.find(v => v.id === ch.volumeId)?.volumeNumber ?? 0) === volume)
        chapter = Math.floor(Math.max(0, ...previous.map(ch => ch.chapterNumber))) + 1
        while (reserved.has(slot(volume, chapter))) chapter += 1
        reserved.add(slot(volume, chapter))
      }
      return {
        id: uuid(), file, volume, chapter, progress: 0, state: 'pending', autoFilename: true,
        filename: props.action === 'ADD' ? proposedName(file, volume, chapter) : file.name,
      }
    })
    phase.value = 'upload'
  } catch (cause) {
    error.value = extractApiErrorMessage(cause, t('imports.failed'))
  } finally {
    busy.value = false
  }
}

function onFiles(event: Event): void {
  const input = event.target as HTMLInputElement
  if (input.files?.length) void select(Array.from(input.files))
  input.value = ''
}

function applyNumbers(): void {
  rows.value.forEach((row, i) => {
    if (row.state === 'done') return
    if (typeof commonVolume.value === 'number') row.volume = commonVolume.value
    if (typeof startNumber.value === 'number') row.chapter = startNumber.value + i
    refreshFilename(row)
  })
}

function refreshFilename(row: Row): void {
  if (row.autoFilename) row.filename = proposedName(row.file, row.volume, row.chapter)
}

async function prepare(): Promise<void> {
  busy.value = true
  try {
    for (const row of rows.value) {
      if (row.job) continue
      row.state = 'uploading'
      row.error = undefined
      try {
        row.job = await stageChapterImport(props.seriesId, row.id, row.file, props.action, props.chapter?.id,
          (percent) => { row.progress = percent })
        row.progress = 100
      } catch (cause) {
        row.error = extractApiErrorMessage(cause, t('imports.failed'))
      } finally {
        row.state = 'pending'
      }
    }
    // A partial batch stays staged until every selected file has arrived.
    if (rows.value.some(row => !row.job)) return
    phase.value = 'analyze'
    for (const row of rows.value) {
      if (row.job?.status === 'READY' || row.state === 'done') continue
      row.state = 'analyzing'
      row.error = undefined
      try {
        row.job = await analyzeChapterImport(props.seriesId, row.id)
      } catch (cause) {
        row.error = extractApiErrorMessage(cause, t('imports.failed'))
      } finally {
        row.state = 'pending'
      }
    }
    phase.value = 'review'
  } finally {
    busy.value = false
  }
}

const canRegister = computed(() => rows.value.some(row => row.job?.status === 'READY' && !conflict(row)))
async function register(): Promise<void> {
  busy.value = true
  let changed = false
  try {
    for (const row of rows.value) {
      if (row.job?.status !== 'READY' || conflict(row)) continue
      row.state = 'moving'
      row.error = undefined
      try {
        row.job = await commitChapterImport(props.seriesId, row.id, {
          filename: row.filename, volumeNumber: row.volume, chapterNumber: row.chapter,
          confirmPageReset: confirmReset.value,
        })
        row.state = 'done'
        changed = true
      } catch (cause) {
        row.error = extractApiErrorMessage(cause, t('imports.failed'))
        row.state = 'pending'
        if (props.action === 'REPLACE') {
          confirmReset.value = false
          row.job = await analyzeChapterImport(props.seriesId, row.id).catch(() => row.job)
        }
      }
    }
  } finally {
    busy.value = false
    if (changed) emit('registered')
  }
}

async function clearJobs(): Promise<void> {
  await Promise.allSettled(rows.value.filter(row => row.job && row.state !== 'done')
    .map(row => cancelChapterImport(props.seriesId, row.id)))
}

async function close(): Promise<void> {
  if (busy.value) return
  void clearJobs()
  emit('close')
}

onMounted(async () => {
  await nextTick()
  dialog.value?.showModal()
  if (props.initialFiles?.length) void select(props.initialFiles)
})

function drop(event: DragEvent): void {
  if (!busy.value && event.dataTransfer?.files.length) void select(Array.from(event.dataTransfer.files))
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="chapter-import-title" class="import-dialog" @cancel.prevent="close"
    @dragover.prevent.stop @drop.prevent.stop="drop">
    <h2 id="chapter-import-title" class="text-base font-semibold">{{ t(titleKey) }}</h2>
    <p class="my-2 text-sm text-[var(--muted-foreground)]">{{ chapter?.title || title }}</p>
    <input ref="fileInput" type="file" class="sr-only" :accept="accepted" :multiple="action === 'ADD'" @change="onFiles">
    <button type="button" class="import-drop" :disabled="busy" @click="fileInput?.click()">
      {{ t('imports.chooseFiles') }}
    </button>
    <p v-if="error" role="alert" class="my-2 text-sm text-[var(--danger-foreground)]">{{ error }}</p>

    <div v-if="action === 'ADD' && rows.length > 1 && !finished" class="my-4 flex flex-wrap items-end gap-2">
      <label>{{ t('imports.commonVolume') }} <input v-model.number="commonVolume" type="number" min="0" step="any"></label>
      <label>{{ t('imports.startNumber') }} <input v-model.number="startNumber" type="number" min="0" step="any"></label>
      <button type="button" :disabled="busy" @click="applyNumbers">{{ t('imports.applyNumbers') }}</button>
    </div>
    <p v-if="rows.length" class="my-3 text-sm">{{ t('imports.uploadCount', { done: completedUploads, total: rows.length }) }}</p>

    <ul v-if="rows.length" class="space-y-2">
      <li v-for="row in rows" :key="row.id" class="rounded border border-[var(--border)] p-3">
        <p class="break-all text-sm text-[var(--muted-foreground)]">{{ row.file.name }}</p>
        <div v-if="action === 'ADD'" class="my-2 flex flex-wrap gap-2">
          <label class="grow basis-56">{{ t('imports.filename') }} <input v-model="row.filename" @input="row.autoFilename = false" :disabled="busy || row.state === 'done'"></label>
          <label>{{ t('imports.volume') }} <input v-model.number="row.volume" @change="refreshFilename(row)" type="number" min="0" step="any" :disabled="busy || row.state === 'done'"></label>
          <label>{{ t('imports.chapter') }} <input v-model.number="row.chapter" @change="refreshFilename(row)" type="number" min="0" step="any" :disabled="busy || row.state === 'done'"></label>
        </div>
        <p v-if="action === 'ADD' && row.job &&
          ((row.job.suggestedVolume !== null && row.job.suggestedVolume !== row.volume) ||
            (row.job.suggestedChapter !== null && row.job.suggestedChapter !== row.chapter))"
          class="text-sm text-[var(--warning-foreground)]">
          {{ t('imports.metadataMismatch', { volume: row.job.suggestedVolume ?? '–', chapter: row.job.suggestedChapter ?? '–' }) }}
        </p>
        <p v-if="row.job?.newPages != null && row.job.oldPages != null" class="text-sm">
          {{ t('imports.pageCounts', { before: row.job.oldPages, after: row.job.newPages }) }}
        </p>
        <p v-if="row.job?.impact" class="mt-1 text-sm text-[var(--muted-foreground)]">
          {{ t('imports.transferImpact', row.job.impact) }}
        </p>
        <p v-if="conflict(row)" class="text-sm text-[var(--danger-foreground)]">{{ t('imports.conflict') }}</p>
        <p v-if="row.error" role="alert" class="text-sm text-[var(--danger-foreground)]">{{ row.error }}</p>
        <p v-if="row.state !== 'pending'" aria-live="polite" class="text-sm">
          {{ t(`imports.${row.state}`, { percent: row.progress }) }}
        </p>
        <progress v-if="row.state === 'uploading'" :value="row.progress" max="100" class="w-full" />
      </li>
    </ul>

    <label v-if="resetRequired" class="my-4 flex items-start gap-2">
      <input v-model="confirmReset" type="checkbox"> {{ t('imports.confirmReset') }}
    </label>
    <div class="mt-4 flex flex-wrap justify-end gap-2">
      <button type="button" :disabled="busy" @click="close">{{ t('common.close') }}</button>
      <button v-if="!finished && (phase !== 'review' || rows.some(row => row.job?.status === 'STAGED'))"
        type="button" :disabled="busy || !rows.length" @click="prepare">{{ t('imports.prepare') }}</button>
      <button v-if="phase === 'review' && !finished" type="button"
        :disabled="busy || !canRegister || (resetRequired && !confirmReset)" @click="register">{{ t('imports.register') }}</button>
    </div>
  </dialog>
</template>

<style scoped>
.import-dialog {
  margin: auto;
  width: min(46rem, calc(100% - 2rem));
  max-height: 90dvh;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--card);
  color: var(--foreground);
  padding: 1rem;
}
.import-dialog::backdrop { background: rgb(0 0 0 / 60%); }
.import-dialog label { font-size: .875rem; }
.import-dialog input:not([type='checkbox'], [type='file']) {
  display: block;
  width: 100%;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-subtle);
  padding: .35rem .5rem;
}
.import-dialog input[type='number'] { width: 5rem; }
.import-dialog button {
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-subtle);
  padding: .5rem .8rem;
}
.import-dialog button:disabled { opacity: .5; }
.import-dialog .import-drop { width: 100%; border-style: dashed; padding: 1rem; }
</style>
