import fs from 'node:fs/promises'
import path from 'node:path'
import zlib from 'node:zlib'
import { expect, type APIRequestContext, type Page } from '@playwright/test'

export interface E2ECredentials {
  username: string
  password: string
}

export interface E2ESeriesInfo {
  id: number
  title: string
  totalPages: number
}

export interface E2EChapterInfo {
  id: number
  seriesId: number
  title: string
  totalPages: number
}

export interface E2ETestData {
  series: E2ESeriesInfo
  chapter: E2EChapterInfo
  seededLibraryId: number | null
  seededWatchDir: string | null
}

export function getE2ECredentials(): E2ECredentials {
  return {
    username: process.env.E2E_USERNAME || 'admin',
    password: process.env.E2E_PASSWORD || 'admin1234',
  }
}

function buildCrc32Table(): Uint32Array {
  const table = new Uint32Array(256)
  for (let i = 0; i < 256; i++) {
    let c = i
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    }
    table[i] = c >>> 0
  }
  return table
}

const CRC32_TABLE = buildCrc32Table()

function crc32(data: Buffer): number {
  let crc = 0xffffffff
  for (let i = 0; i < data.length; i++) {
    crc = CRC32_TABLE[(crc ^ data[i]) & 0xff] ^ (crc >>> 8)
  }
  return (crc ^ 0xffffffff) >>> 0
}

function createPngChunk(type: string, payload: Buffer): Buffer {
  const typeBuf = Buffer.from(type, 'ascii')
  const lengthBuf = Buffer.alloc(4)
  lengthBuf.writeUInt32BE(payload.length, 0)
  const crcInput = Buffer.concat([typeBuf, payload])
  const crcBuf = Buffer.alloc(4)
  crcBuf.writeUInt32BE(crc32(crcInput), 0)
  return Buffer.concat([lengthBuf, typeBuf, payload, crcBuf])
}

/**
 * 외부 이미지 라이브러리 없이 지정 크기/색상의 유효한 PNG 바이너리를 생성합니다.
 */
export function createTestPngBuffer(
  width: number,
  height: number,
  rgb: readonly [number, number, number],
): Buffer {
  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 2 // color type: RGB
  ihdr[10] = 0 // compression
  ihdr[11] = 0 // filter
  ihdr[12] = 0 // interlace

  const rowSize = 1 + width * 3
  const raw = Buffer.alloc(rowSize * height)
  const [r, g, b] = rgb
  for (let y = 0; y < height; y++) {
    const rowStart = y * rowSize
    raw[rowStart] = 0 // filter type None
    for (let x = 0; x < width; x++) {
      const px = rowStart + 1 + x * 3
      raw[px] = r
      raw[px + 1] = g
      raw[px + 2] = b
    }
  }

  const compressed = zlib.deflateSync(raw)
  return Buffer.concat([
    signature,
    createPngChunk('IHDR', ihdr),
    createPngChunk('IDAT', compressed),
    createPngChunk('IEND', Buffer.alloc(0)),
  ])
}

/**
 * 무압축(STORE) ZIP/CBZ 아카이브를 메모리에서 생성합니다.
 */
export function createTestCbzBuffer(pageCount = 6): Buffer {
  const palette: readonly (readonly [number, number, number])[] = [
    [42, 67, 101],
    [45, 96, 84],
    [116, 66, 16],
    [99, 45, 91],
    [55, 65, 81],
    [127, 29, 29],
  ]

  const localParts: Buffer[] = []
  const centralParts: Buffer[] = []
  let offset = 0

  for (let i = 1; i <= pageCount; i++) {
    const fileName = `${String(i).padStart(3, '0')}.png`
    const nameBuf = Buffer.from(fileName, 'utf8')
    const color = palette[(i - 1) % palette.length]
    const fileData = createTestPngBuffer(400, 900, color)
    const checksum = crc32(fileData)

    const localHeader = Buffer.alloc(30)
    localHeader.writeUInt32LE(0x04034b50, 0)
    localHeader.writeUInt16LE(20, 4) // version needed
    localHeader.writeUInt16LE(0, 6) // flags
    localHeader.writeUInt16LE(0, 8) // method: STORE
    localHeader.writeUInt16LE(0, 10) // mod time
    localHeader.writeUInt16LE(0, 12) // mod date
    localHeader.writeUInt32LE(checksum, 14)
    localHeader.writeUInt32LE(fileData.length, 18)
    localHeader.writeUInt32LE(fileData.length, 22)
    localHeader.writeUInt16LE(nameBuf.length, 26)
    localHeader.writeUInt16LE(0, 28) // extra length

    localParts.push(localHeader, nameBuf, fileData)

    const centralHeader = Buffer.alloc(46)
    centralHeader.writeUInt32LE(0x02014b50, 0)
    centralHeader.writeUInt16LE(20, 4) // version made by
    centralHeader.writeUInt16LE(20, 6) // version needed
    centralHeader.writeUInt16LE(0, 8) // flags
    centralHeader.writeUInt16LE(0, 10) // method: STORE
    centralHeader.writeUInt16LE(0, 12) // mod time
    centralHeader.writeUInt16LE(0, 14) // mod date
    centralHeader.writeUInt32LE(checksum, 16)
    centralHeader.writeUInt32LE(fileData.length, 20)
    centralHeader.writeUInt32LE(fileData.length, 24)
    centralHeader.writeUInt16LE(nameBuf.length, 28)
    centralHeader.writeUInt16LE(0, 30) // extra length
    centralHeader.writeUInt16LE(0, 32) // comment length
    centralHeader.writeUInt16LE(0, 34) // disk number
    centralHeader.writeUInt16LE(0, 36) // internal attrs
    centralHeader.writeUInt32LE(0, 38) // external attrs
    centralHeader.writeUInt32LE(offset, 42)

    centralParts.push(centralHeader, nameBuf)
    offset += localHeader.length + nameBuf.length + fileData.length
  }

  const centralDirectory = Buffer.concat(centralParts)
  const eocd = Buffer.alloc(22)
  eocd.writeUInt32LE(0x06054b50, 0)
  eocd.writeUInt16LE(0, 4)
  eocd.writeUInt16LE(0, 6)
  eocd.writeUInt16LE(pageCount, 8)
  eocd.writeUInt16LE(pageCount, 10)
  eocd.writeUInt32LE(centralDirectory.length, 12)
  eocd.writeUInt32LE(offset, 16)
  eocd.writeUInt16LE(0, 20)

  return Buffer.concat([...localParts, centralDirectory, eocd])
}

async function readXsrfToken(request: APIRequestContext): Promise<string | null> {
  const state = await request.storageState()
  const cookie = state.cookies.find((item) => item.name === 'XSRF-TOKEN')
  return cookie?.value ? decodeURIComponent(cookie.value) : null
}

async function getCsrfHeaders(request: APIRequestContext): Promise<Record<string, string>> {
  let token = await readXsrfToken(request)
  if (!token) {
    await request.get('/api/auth/me').catch(() => undefined)
    token = await readXsrfToken(request)
  }
  if (!token) {
    await request.get('/api/auth/status').catch(() => undefined)
    token = await readXsrfToken(request)
  }
  return token ? { 'X-XSRF-TOKEN': token } : {}
}

/**
 * API 컨텍스트에서 최초 관리자 설정 또는 로그인을 완료합니다.
 */
export async function authenticateApiContext(
  request: APIRequestContext,
  credentials: E2ECredentials = getE2ECredentials(),
): Promise<void> {
  const statusRes = await request.get('/api/auth/status')
  if (!statusRes.ok()) {
    throw new Error(`인증 상태 조회 실패: HTTP ${statusRes.status()}`)
  }
  const status = (await statusRes.json()) as {
    setupRequired?: boolean
    authenticated?: boolean
  }

  if (status.authenticated) {
    await request.get('/api/auth/me').catch(() => undefined)
    return
  }

  const csrfHeaders = await getCsrfHeaders(request)

  if (status.setupRequired) {
    const setupRes = await request.post('/api/auth/setup', {
      headers: csrfHeaders,
      data: {
        username: credentials.username,
        password: credentials.password,
      },
    })
    if (!setupRes.ok()) {
      throw new Error(`초기 관리자 계정 생성 실패: HTTP ${setupRes.status()}`)
    }
    await request.get('/api/auth/me').catch(() => undefined)
    return
  }

  const loginRes = await request.post('/api/auth/login', {
    headers: csrfHeaders,
    data: {
      username: credentials.username,
      password: credentials.password,
    },
  })
  if (!loginRes.ok()) {
    throw new Error(
      `API 로그인 실패 (username=${credentials.username}): HTTP ${loginRes.status()}`,
    )
  }
  await request.get('/api/auth/me').catch(() => undefined)
}

/**
 * UI(`/login`)를 통해 최초 관리자 생성 또는 로그인을 수행합니다.
 */
export async function loginViaUi(
  page: Page,
  credentials: E2ECredentials = getE2ECredentials(),
): Promise<void> {
  await page.goto('/login')

  // 이미 로그인된 세션이면 자동으로 `/`로 리다이렉트됩니다.
  await page.waitForLoadState('networkidle')
  if (!page.url().includes('/login')) {
    return
  }

  const usernameInput = page.locator('#username')
  const passwordInput = page.locator('#password')
  const passwordConfirmInput = page.locator('#password-confirm')

  await expect(usernameInput).toBeVisible()
  await usernameInput.fill(credentials.username)
  await passwordInput.fill(credentials.password)

  if (await passwordConfirmInput.isVisible()) {
    await passwordConfirmInput.fill(credentials.password)
  }

  await page.locator('button[type="submit"]').click()
  await expect(page).not.toHaveURL(/\/login(?:\?|$)/)
}

async function findExistingChapter(
  request: APIRequestContext,
  minPages: number,
): Promise<{ series: E2ESeriesInfo; chapter: E2EChapterInfo } | null> {
  const seriesRes = await request.get('/api/series')
  if (!seriesRes.ok()) return null

  const seriesList = (await seriesRes.json()) as E2ESeriesInfo[]
  for (const series of seriesList) {
    if ((series.totalPages ?? 0) < minPages) continue
    const detailRes = await request.get(`/api/series/${series.id}`)
    if (!detailRes.ok()) continue
    const detail = (await detailRes.json()) as {
      series: E2ESeriesInfo
      chapters: E2EChapterInfo[]
    }
    const chapter = detail.chapters.find((item) => item.totalPages >= minPages)
    if (chapter) {
      return { series: detail.series, chapter }
    }
  }
  return null
}

/**
 * 테스트에 필요한 서재/작품/회차(최소 4페이지)를 준비합니다.
 * - `E2E_SEED_FRESH=1`이 아니고 기존에 4페이지 이상 회차가 있으면 재사용합니다.
 * - 그렇지 않으면 서버의 감시 루트 경로(`GET /api/admin/directories` 또는 `E2E_WATCH_ROOT`) 아래에
 *   임시 `.cbz`를 생성하고 API로 서재 등록 + 스캔을 실행합니다.
 */
export async function ensureE2ETestData(
  request: APIRequestContext,
  minPages = 4,
): Promise<E2ETestData> {
  await authenticateApiContext(request)

  if (process.env.E2E_SEED_FRESH !== '1') {
    const existing = await findExistingChapter(request, minPages)
    if (existing) {
      return {
        series: existing.series,
        chapter: existing.chapter,
        seededLibraryId: null,
        seededWatchDir: null,
      }
    }
  }

  const dirsRes = await request.get('/api/admin/filesystem/dirs')
  if (!dirsRes.ok()) {
    throw new Error(
      `테스트 시딩용 디렉터리 조회 실패: HTTP ${dirsRes.status()}. 기존 테스트 데이터를 준비하거나 관리자 계정으로 실행하세요.`,
    )
  }
  const dirsData = (await dirsRes.json()) as { rootPath: string }
  const watchRoot = process.env.E2E_WATCH_ROOT || dirsData.rootPath
  const runId = `e2e-${Date.now()}`
  const watchDir = path.join(watchRoot, 'playwright-e2e', runId)
  const seriesDir = path.join(watchDir, `E2E 테스트 작품 ${runId}`)
  const cbzPath = path.join(seriesDir, '001화.cbz')

  await fs.mkdir(seriesDir, { recursive: true })
  await fs.writeFile(cbzPath, createTestCbzBuffer(Math.max(6, minPages)))

  const csrfHeaders = await getCsrfHeaders(request)
  const createLibRes = await request.post('/api/libraries', {
    headers: csrfHeaders,
    data: {
      name: `E2E Test Library ${runId}`,
      type: 'MANGA',
      groupingMode: 'AUTO_SERIES',
      defaultStorageType: 'LOCAL',
      watchPath: watchDir,
      watchPaths: [watchDir],
      deleteSourceAfterIngest: false,
      defaultReadDirection: 'LTR',
      defaultPageSize: 1,
      defaultFirstPageSingle: false,
    },
  })
  if (!createLibRes.ok()) {
    await fs.rm(watchDir, { recursive: true, force: true }).catch(() => undefined)
    throw new Error(`테스트 서재 생성 실패: HTTP ${createLibRes.status()} ${await createLibRes.text()}`)
  }

  const createdLibrary = (await createLibRes.json()) as { id: number }
  const scanRes = await request.post(`/api/libraries/${createdLibrary.id}/scan`, {
    headers: await getCsrfHeaders(request),
  })
  if (!scanRes.ok()) {
    await request
      .delete(`/api/libraries/${createdLibrary.id}`, {
        headers: await getCsrfHeaders(request),
      })
      .catch(() => undefined)
    await fs.rm(watchDir, { recursive: true, force: true }).catch(() => undefined)
    throw new Error(`테스트 서재 스캔 실패: HTTP ${scanRes.status()} ${await scanRes.text()}`)
  }

  const seriesRes = await request.get('/api/series', {
    params: { libraryId: String(createdLibrary.id) },
  })
  const seriesList = (await seriesRes.json()) as E2ESeriesInfo[]
  const seededSeries = seriesList[0]
  if (!seededSeries) {
    throw new Error('테스트 서재 스캔 후 생성된 작품을 찾지 못했습니다.')
  }

  const detailRes = await request.get(`/api/series/${seededSeries.id}`)
  const detail = (await detailRes.json()) as {
    series: E2ESeriesInfo
    chapters: E2EChapterInfo[]
  }
  const seededChapter = detail.chapters.find((item) => item.totalPages >= minPages)
  if (!seededChapter) {
    throw new Error('테스트 서재 스캔 후 생성된 회차를 찾지 못했습니다.')
  }

  return {
    series: detail.series,
    chapter: seededChapter,
    seededLibraryId: createdLibrary.id,
    seededWatchDir: watchDir,
  }
}

export async function cleanupE2ETestData(
  request: APIRequestContext,
  data: E2ETestData | null,
): Promise<void> {
  if (!data) return
  if (data.seededLibraryId !== null) {
    await authenticateApiContext(request).catch(() => undefined)
    await request
      .delete(`/api/libraries/${data.seededLibraryId}`, {
        headers: await getCsrfHeaders(request),
      })
      .catch(() => undefined)
  }
  if (data.seededWatchDir) {
    await fs.rm(data.seededWatchDir, { recursive: true, force: true }).catch(() => undefined)
  }
}

/**
 * 리더 상단/하단 툴바가 숨겨진 상태면 중앙을 클릭해 노출합니다.
 */
export async function ensureReaderChromeVisible(page: Page): Promise<void> {
  const slider = page.getByLabel('페이지 이동 슬라이더')
  if (await slider.isVisible()) {
    return
  }
  const centerToggle = page.getByRole('button', { name: '툴바 토글' })
  if (await centerToggle.isVisible()) {
    await centerToggle.click()
  } else {
    const viewport = page.viewportSize() ?? { width: 1280, height: 800 }
    await page.mouse.click(viewport.width / 2, viewport.height / 2)
  }
  await expect(slider).toBeVisible()
}

/**
 * 리더 페이지로 이동하고 초기 설정 조회(`/api/reader-settings/resolve`) 및 슬라이더 활성화까지 대기합니다.
 */
export async function gotoReaderReady(page: Page, chapterId: number): Promise<void> {
  const settingsResolvePromise = page
    .waitForResponse(
      (res) =>
        res.url().includes('/api/reader-settings/resolve') &&
        res.request().method() === 'GET' &&
        res.ok(),
      { timeout: 15_000 },
    )
    .catch(() => undefined)

  await page.goto(`/reader/${chapterId}`)
  await settingsResolvePromise
  await expect(page.getByLabel('페이지 이동 슬라이더')).toBeVisible()
  await expect(page.getByLabel('페이지 이동 슬라이더')).toBeEnabled()
}

/**
 * 리더 설정 팝업을 열어 읽기 방향 및 페이지 분할 옵션을 전환합니다.
 */
export async function configureReaderMode(
  page: Page,
  options: {
    directionLabel: '웹툰 (TB)' | '좌→우 (LTR)' | '우→좌 (RTL)'
    pageSizeLabel?: '1P (단면)' | '2P (양면)'
  },
): Promise<void> {
  await ensureReaderChromeVisible(page)
  const settingsBtn = page.getByRole('button', { name: '보기 설정' })
  await settingsBtn.click()

  const dialog = page.getByRole('dialog')
  await expect(dialog).toBeVisible()

  const directionBtn = dialog.getByRole('button', { name: options.directionLabel })
  await expect(directionBtn).toBeVisible()
  const directionAlreadyActive = await directionBtn.evaluate((el) =>
    el.className.includes('bg-[var(--primary)]'),
  )
  if (!directionAlreadyActive) {
    const savePromise = page
      .waitForResponse(
        (res) =>
          res.url().includes('/api/reader-settings') &&
          res.request().method() === 'PUT' &&
          res.ok(),
        { timeout: 10_000 },
      )
      .catch(() => undefined)
    await directionBtn.click()
    await savePromise
    await expect(directionBtn).toHaveClass(/bg-\[var\(--primary\)\]/)
  }

  if (options.pageSizeLabel) {
    const sizeBtn = dialog.getByRole('button', { name: options.pageSizeLabel })
    await expect(sizeBtn).toBeVisible()
    const sizeAlreadyActive = await sizeBtn.evaluate((el) =>
      el.className.includes('bg-[var(--primary)]'),
    )
    if (!sizeAlreadyActive) {
      const savePromise = page
        .waitForResponse(
          (res) =>
            res.url().includes('/api/reader-settings') &&
            res.request().method() === 'PUT' &&
            res.ok(),
          { timeout: 10_000 },
        )
        .catch(() => undefined)
      await sizeBtn.click()
      await savePromise
      await expect(sizeBtn).toHaveClass(/bg-\[var\(--primary\)\]/)
    }
  }

  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
}

/**
 * 페이지 이동 슬라이더를 지정 페이지로 이동하고 input/change 이벤트를 발생시킵니다.
 */
export async function jumpWithPageSlider(page: Page, targetPage: number): Promise<void> {
  await ensureReaderChromeVisible(page)
  const slider = page.getByLabel('페이지 이동 슬라이더')
  await expect(slider).toBeEnabled()
  await slider.evaluate((el, value) => {
    const input = el as HTMLInputElement
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set
    setter?.call(input, String(value))
    input.dispatchEvent(new Event('input', { bubbles: true }))
    input.dispatchEvent(new Event('change', { bubbles: true }))
  }, targetPage)
}
