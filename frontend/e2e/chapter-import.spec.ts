import { expect, test } from '@playwright/test'
import {
  cleanupE2ETestData,
  createTestCbzBuffer,
  ensureE2ETestData,
  ensureReaderChromeVisible,
  gotoReaderReady,
  loginViaUi,
} from './helpers'

test('drops a batch into the current series, then opens the archive with a browser-specific reader profile', async ({
  page, browser, request,
}) => {
  test.skip(process.env.E2E_SEED_FRESH !== '1', 'This test writes files to a fresh disposable library')
  const fixture = await ensureE2ETestData(request)
  try {
    await loginViaUi(page)
    await page.goto(`/series/${fixture.series.id}`)
    await expect(page.getByRole('button', { name: '파일 추가' }).first()).toBeVisible()
    const transfer = await page.evaluateHandle((files) => {
      const transfer = new DataTransfer()
      for (const file of files) transfer.items.add(new File([new Uint8Array(file.bytes)], file.name))
      return transfer
    }, [
      { name: '12.5화.cbz', bytes: Array.from(createTestCbzBuffer(2)) },
      { name: '02화.cbz', bytes: Array.from(createTestCbzBuffer(1)) },
    ])
    await page.getByRole('heading', { level: 1, name: fixture.series.title }).dispatchEvent('drop', { dataTransfer: transfer })
    const modal = page.getByRole('dialog', { name: '파일 추가' })
    await expect(modal).toBeVisible()
    const numbers = modal.getByRole('spinbutton', { name: '화', exact: true })
    await expect(numbers.nth(0)).toHaveValue('2')
    await expect(numbers.nth(1)).toHaveValue('12.5')
    let staged = 0
    let analyzed = 0
    await page.route(/\/chapter-imports\/[a-f0-9-]+$/, async route => {
      if (route.request().method() === 'POST' && ++staged === 2) {
        await route.fulfill({ status: 503, body: '{}' })
      } else {
        await route.continue()
      }
    })
    await page.route('**/chapter-imports/*/analyze', async route => {
      analyzed += 1
      await route.continue()
    })
    await modal.getByRole('button', { name: '업로드 및 분석' }).click()
    await expect(modal.getByRole('alert')).toBeVisible()
    await expect(modal.getByText('전송 완료 1/2')).toBeVisible()
    expect(analyzed).toBe(0)
    await modal.getByRole('button', { name: '업로드 및 분석' }).click()
    await expect(modal.getByText('전송 완료 2/2')).toBeVisible()
    await modal.getByRole('button', { name: '등록 확정' }).click()
    await expect(modal.getByText('등록 완료')).toHaveCount(2)
    await modal.getByRole('button', { name: '닫기' }).click()
    await expect(page.getByText(`${fixture.series.title} 2화`, { exact: true })).toBeVisible()

    const detail = await (await request.get(`/api/series/${fixture.series.id}`)).json() as {
      chapters: { id: number; chapterNumber: number }[]
    }
    const chapter = detail.chapters.find(chapter => chapter.chapterNumber === 2)!
    const downloaded = await request.get(`/api/chapters/${chapter.id}/download`)
    expect(await downloaded.body()).toEqual(createTestCbzBuffer(1))

    await page.getByRole('button', { name: '파일 추가', exact: true }).first().click()
    await modal.locator('input[type=file]').setInputFiles({
      name: '07화.cbz', mimeType: 'application/vnd.comicbook+zip', buffer: createTestCbzBuffer(3),
    })
    await expect(modal.getByRole('spinbutton', { name: '화', exact: true })).toHaveValue('7')
    await modal.getByRole('button', { name: '업로드 및 분석' }).click()
    await modal.getByRole('button', { name: '등록 확정' }).click()
    await expect(modal.getByText('등록 완료')).toHaveCount(1)
    await modal.getByRole('button', { name: '닫기' }).click()

    await gotoReaderReady(page, fixture.chapter.id)
    await ensureReaderChromeVisible(page)
    await page.getByRole('button', { name: '보기 설정' }).click()
    await page.getByLabel('기기 프로필', { exact: false }).selectOption('PHONE')
    await page.getByRole('button', { name: '2P (양면)' }).click()
    await page.getByRole('dialog').getByRole('button', { name: '저장', exact: true }).click()
    await expect.poll(async () => {
      const response = await request.get(`/api/reader-settings/resolve?chapterId=${fixture.chapter.id}&deviceKey=PHONE`)
      return (await response.json()).settings.pageSize
    }).toBe(2)

    const other = await browser.newPage()
    try {
      await loginViaUi(other)
      await gotoReaderReady(other, fixture.chapter.id)
      await ensureReaderChromeVisible(other)
      await other.getByRole('button', { name: '보기 설정' }).click()
      await expect(other.getByLabel('기기 프로필', { exact: false })).toHaveValue('DEFAULT')
    } finally {
      await other.close()
    }
  } finally {
    await cleanupE2ETestData(request, fixture)
  }
})
