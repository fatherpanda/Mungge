import apiClient from './client'

export type ImportAction = 'ADD' | 'RELINK' | 'REPLACE'

export interface ImportSuggestion {
  filename: string
  volumeNumber: number
  chapterNumber: number | null
}

export interface ChapterImportJob {
  id: string
  status: 'STAGED' | 'READY' | 'DONE' | 'FAILED'
  newPages: number | null
  oldPages: number | null
  impact: {
    movedPositions: number
    movedBookmarks: number
    archivedPositions: number
    archivedBookmarks: number
  } | null
  pageLayout: 'SAME' | 'DIFFERENT' | 'UNKNOWN' | null
  suggestedVolume: number | null
  suggestedChapter: number | null
}

function base(seriesId: number): string {
  return `/admin/series/${seriesId}/chapter-imports`
}

export async function previewChapterImports(seriesId: number, filenames: string[]): Promise<ImportSuggestion[]> {
  return (await apiClient.post<ImportSuggestion[]>(`${base(seriesId)}/preview`, { filenames })).data
}

export async function stageChapterImport(
  seriesId: number,
  id: string,
  file: File,
  action: ImportAction,
  chapterId: number | undefined,
  onProgress: (percent: number) => void,
): Promise<ChapterImportJob> {
  const form = new FormData()
  form.set('file', file)
  form.set('action', action)
  if (chapterId !== undefined) form.set('chapterId', String(chapterId))
  return (await apiClient.post<ChapterImportJob>(`${base(seriesId)}/${id}`, form, {
    timeout: 0,
    onUploadProgress: ({ progress }) => onProgress(Math.floor((progress ?? 0) * 100)),
  })).data
}

export async function analyzeChapterImport(seriesId: number, id: string): Promise<ChapterImportJob> {
  return (await apiClient.post<ChapterImportJob>(`${base(seriesId)}/${id}/analyze`, undefined, { timeout: 0 })).data
}

export async function commitChapterImport(seriesId: number, id: string, request: {
  filename: string
  volumeNumber: number
  chapterNumber: number
  confirmPageReset: boolean
}): Promise<ChapterImportJob> {
  return (await apiClient.post<ChapterImportJob>(`${base(seriesId)}/${id}/commit`, request, { timeout: 0 })).data
}

export async function cancelChapterImport(seriesId: number, id: string): Promise<void> {
  await apiClient.delete(`${base(seriesId)}/${id}`)
}
