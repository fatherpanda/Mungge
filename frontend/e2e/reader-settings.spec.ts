import { expect, test } from '@playwright/test'
import { cleanupE2ETestData, ensureE2ETestData, gotoReaderReady } from './helpers'

test('preview, cancel and save reader settings across device profiles', async ({ page }) => {
  test.skip(process.env.E2E_SEED_FRESH !== '1', 'Requires a disposable library')
  const fixture = await ensureE2ETestData(page.request)
  try {
    const id = fixture.chapter.id
    await gotoReaderReady(page, id)
    const dialog = page.getByRole('dialog')
    const open = page.getByRole('button', { name: '보기 설정' })
    const image = page.locator('img[src*="/pages/"]').first()
    let writes = 0
    page.on('request', req => {
      if (req.url().includes('/reader-settings') && req.method() !== 'GET') writes++
    })
    for (const save of [false, true]) {
      await open.click()
      const profile = dialog.getByLabel('기기 프로필')
      await expect(profile).toHaveValue('DEFAULT')
      await profile.selectOption('PHONE')
      await dialog.getByRole('button', { name: '2P (양면)' }).click()
      await dialog.getByLabel('첫 페이지 표지 단독 표시').check()
      await dialog.getByRole('button', { name: '종이' }).click()
      await dialog.getByRole('button', { name: /고급/ }).click()
      await dialog.locator('#brightness').fill('80')
      await dialog.locator('#contrast').fill('120')
      await dialog.locator('#gutter').fill('16')
      await dialog.getByLabel('툴바 자동 숨김').selectOption('0')
      await expect(image).toHaveCSS('filter', 'brightness(0.8) contrast(1.2)')
      await expect(image.locator('..')).toHaveCSS('gap', '16px')
      await expect(page.locator('.reader-theme-scope')).toHaveCSS('background-color', 'rgb(244, 236, 216)')
      expect(writes).toBe(0)
      await dialog.getByRole('button', { name: save ? '저장' : '취소', exact: true }).click()
      await expect(dialog).toBeHidden()
      if (!save) await expect(image).toHaveCSS('filter', 'none')
    }
    expect(writes).toBe(1)
    for (const deviceKey of ['PHONE', 'PC']) {
      const response = await page.request.get(`/api/reader-settings/resolve?chapterId=${id}&deviceKey=${deviceKey}`)
      const { settings, sources } = await response.json()
      expect(settings).toMatchObject({
        pageSize: deviceKey === 'PHONE' ? 2 : 1, firstPageSingle: true,
        brightness: 80, contrast: 120, gutter: 16, autoHideMs: 0,
      })
      expect(sources.firstPageSingle).toBe('CHAPTER')
    }
  } finally {
    await cleanupE2ETestData(page.request, fixture)
  }
})
