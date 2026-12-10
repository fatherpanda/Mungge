import { expect, test } from '@playwright/test'
import {
  cleanupE2ETestData,
  configureReaderMode,
  ensureE2ETestData,
  ensureReaderChromeVisible,
  gotoReaderReady,
  jumpWithPageSlider,
  loginViaUi,
  type E2ETestData,
} from './helpers'

test.describe.serial('Manhwa Cloud 핵심 E2E 플로우', () => {
  let testData: E2ETestData | null = null

  test.beforeAll(async ({ request }) => {
    testData = await ensureE2ETestData(request, 4)
  })

  test.afterAll(async ({ request }) => {
    await cleanupE2ETestData(request, testData)
  })

  test('1. 로그인 → 서재 → 작품 상세 → 리더 진입', async ({ page }) => {
    if (!testData) throw new Error('테스트 데이터가 초기화되지 않았습니다.')
    const { series } = testData

    await loginViaUi(page)

    // 서재 이동
    const libraryLink = page.locator('a[href="/library"]').first()
    if (await libraryLink.isVisible()) {
      await libraryLink.click()
    } else {
      await page.goto('/library')
    }
    await expect(page).toHaveURL(/\/library(?:\?|$)/)

    // 작품 카드 확인 및 작품 상세 진입
    const seriesEntry = page.locator(`#library-series-${series.id}`)
    await expect(seriesEntry).toBeVisible()
    await seriesEntry.click()
    await expect(page).toHaveURL(new RegExp(`/series/${series.id}(?:\\?|$)`))
    await expect(page.getByRole('heading', { level: 1, name: series.title })).toBeVisible()

    // 리더 진입 (이어읽기 또는 읽기 CTA 클릭)
    const readButton = page.getByRole('button', { name: /^(이어읽기|읽기)$/ }).first()
    await expect(readButton).toBeVisible()
    await readButton.click()

    await expect(page).toHaveURL(/\/reader\/\d+/)
    await expect(page.getByLabel('페이지 이동 슬라이더')).toBeVisible()
  })

  test('2. 웹툰 모드 점프 시 대상 페이지로 이동', async ({ page }) => {
    if (!testData) throw new Error('테스트 데이터가 초기화되지 않았습니다.')
    const { chapter } = testData
    const targetPage = Math.min(4, chapter.totalPages)

    await loginViaUi(page)
    await gotoReaderReady(page, chapter.id)

    await configureReaderMode(page, { directionLabel: '웹툰 (TB)' })

    const webtoonPages = page.locator('[data-webtoon-pages]').first()
    await expect(webtoonPages).toBeVisible()

    await jumpWithPageSlider(page, targetPage)

    const slider = page.getByLabel('페이지 이동 슬라이더')
    await expect(slider).toHaveValue(String(targetPage))

    const targetImage = page
      .locator(`img[data-webtoon-chapter="${chapter.id}"][data-webtoon-page="${targetPage}"]`)
      .first()
    await expect(targetImage).toBeVisible()

    // 점프 후 대상 페이지 이미지가 뷰포트 영역 내에 위치하는지 검증
    await expect
      .poll(async () => {
        const box = await targetImage.boundingBox()
        const viewport = page.viewportSize()
        if (!box || !viewport) return false
        return box.y < viewport.height && box.y + box.height > 0
      })
      .toBe(true)
  })

  test('3. 페이지 모드 읽기 위치 저장 및 새로고침/재진입 복원', async ({ page }) => {
    if (!testData) throw new Error('테스트 데이터가 초기화되지 않았습니다.')
    const { chapter } = testData
    const targetPage = Math.min(3, chapter.totalPages)

    await loginViaUi(page)
    await gotoReaderReady(page, chapter.id)

    await configureReaderMode(page, {
      directionLabel: '좌→우 (LTR)',
      pageSizeLabel: '1P (단면)',
    })

    // 1페이지로 초기화한 뒤 목표 페이지로 이동하며 서버 저장 응답 확인
    await jumpWithPageSlider(page, 1)
    await expect(page.getByLabel('페이지 이동 슬라이더')).toHaveValue('1')

    const progressSavePromise = page.waitForResponse(
      (res) =>
        res.url().includes(`/api/chapters/${chapter.id}/progress`) &&
        res.request().method() === 'PUT' &&
        res.ok(),
    )

    await ensureReaderChromeVisible(page)
    const nextButton = page.getByRole('button', { name: '다음 페이지' })
    for (let step = 1; step < targetPage; step++) {
      await nextButton.click()
    }

    await expect(page.getByLabel('페이지 이동 슬라이더')).toHaveValue(String(targetPage))
    await progressSavePromise

    // 새로고침 후 마지막 읽은 페이지 복원 확인
    await page.reload()
    await ensureReaderChromeVisible(page)
    await expect(page.getByLabel('페이지 이동 슬라이더')).toHaveValue(String(targetPage))
  })

  test('4. 서재 일괄 편집 모달 키보드 순환(Shift+Tab) 및 Escape 포커스 복원', async ({ page }) => {
    if (!testData) throw new Error('테스트 데이터가 초기화되지 않았습니다.')
    const { series } = testData

    await loginViaUi(page)
    await page.goto('/library')

    const seriesEntry = page.locator(`#library-series-${series.id}`)
    await expect(seriesEntry).toBeVisible()

    // 선택 모드 진입 후 작품 선택
    await page.getByRole('button', { name: '선택 모드' }).click()
    const cardCheckbox = seriesEntry.getByRole('checkbox').first()
    if (await cardCheckbox.isVisible()) {
      await cardCheckbox.click()
    } else {
      await seriesEntry.locator('input[type="checkbox"]').first().click()
    }

    // 정보 일괄 편집 모달 열기
    const bulkEditButton = page.getByRole('button', { name: '정보 일괄 편집' })
    await expect(bulkEditButton).toBeVisible()
    await bulkEditButton.click()

    const dialog = page.getByRole('dialog')
    await expect(dialog).toBeVisible()

    // 첫 체크박스에서 Shift+Tab 시 모달 내부 마지막 포커스 요소로 순환 확인
    const firstCheckbox = dialog.locator('input[type="checkbox"]').first()
    await expect(firstCheckbox).toBeVisible()
    await firstCheckbox.focus()
    await expect(firstCheckbox).toBeFocused()

    await page.keyboard.press('Shift+Tab')

    const activeInsideDialog = await dialog.evaluate((el) => {
      const active = document.activeElement
      return Boolean(active && el.contains(active) && active !== el)
    })
    expect(activeInsideDialog).toBe(true)

    // Escape 닫기 후 트리거 버튼(`정보 일괄 편집`)으로 포커스 복원 확인
    await page.keyboard.press('Escape')
    await expect(dialog).toBeHidden()
    await expect(bulkEditButton).toBeFocused()
  })
})
