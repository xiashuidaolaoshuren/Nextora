import { expect, test } from '@playwright/test'

async function dismissDisclosureIfShown(page: import('@playwright/test').Page) {
  const dismiss = page.getByRole('button', { name: 'Got it' })
  if (await dismiss.isVisible().catch(() => false)) {
    await dismiss.click()
  }
}

test('a missing Job shows the not-found message inside the shell', async ({ page }) => {
  const response = await page.goto('/jobs/11111111-1111-4111-8111-111111111111')
  expect(response?.status()).toBe(200)
  await expect(page.getByRole('alert')).toContainText('That record could not be found.')
  await dismissDisclosureIfShown(page)
})

test('client routes reload as the shell, not a 404', async ({ page }) => {
  for (const [path, heading] of [
    ['/', 'Jobs'],
    ['/applications', 'Applications'],
    ['/evidence', 'Evidence'],
    ['/cvs', 'CVs'],
    ['/profile', 'Profile'],
    ['/settings', 'Settings'],
  ] as const) {
    const response = await page.goto(path)
    expect(response?.status(), path).toBe(200)
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible()
    await dismissDisclosureIfShown(page)
  }
})

test('navigation works with the keyboard alone', async ({ page }) => {
  await page.goto('/')
  await dismissDisclosureIfShown(page)
  await page.getByRole('link', { name: 'Jobs' }).focus()
  await page.keyboard.press('Tab')
  await expect(page.getByRole('link', { name: 'Applications' })).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/applications$/)
  await expect(page.getByRole('heading', { level: 1, name: 'Applications' })).toBeVisible()
})

test('the first-run disclosure is dismissed once and does not gate routes', async ({ page }) => {
  await page.goto('/')
  const title = page.getByText('Before you start')
  await expect(title).toBeVisible()
  await expect(page.getByRole('heading', { level: 1, name: 'Jobs' })).toBeVisible()
  await page.getByRole('button', { name: 'Got it' }).click()
  await expect(title).toBeHidden()
  await page.reload()
  await expect(page.getByText('Before you start')).toBeHidden()
  await page.goto('/jobs/1')
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible()
})

test('model status is truthful with no provider key', async ({ page }) => {
  await page.goto('/')
  await expect(
    page.getByText('Stored on this computer · No model: AI actions are off, everything else works.'),
  ).toBeVisible()
})

test('an unknown address shows the app not-found page with status 404', async ({ page }) => {
  const response = await page.goto('/nope')
  expect(response?.status()).toBe(404)
  await expect(page.getByRole('heading', { level: 1, name: 'Page not found' })).toBeVisible()
  await page.getByRole('link', { name: 'Go to Jobs' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Jobs' })).toBeVisible()
})

test('each page sets the tab title to its name and the brand', async ({ page }) => {
  await page.goto('/evidence')
  await expect(page).toHaveTitle('Evidence · Nextora')
  await page.goto('/nope')
  await expect(page).toHaveTitle('Page not found · Nextora')
})

test('the document language follows the chosen locale', async ({ page }) => {
  await page.goto('/')
  await expect(page.locator('html')).toHaveAttribute('lang', 'en')
  await page.goto('/?locale=en-XA')
  await expect(page.locator('html')).toHaveAttribute('lang', 'en-XA')
})

test('focus stays in the page after dismissing the disclosure', async ({ page }) => {
  await page.goto('/')
  await page.getByRole('button', { name: 'Got it' }).click()
  await expect(page.locator('main')).toBeFocused()
})

test('the page does not request a favicon file', async ({ page }) => {
  const favicon: string[] = []
  page.on('request', (request) => {
    if (new URL(request.url()).pathname === '/favicon.ico') {
      favicon.push(request.url())
    }
  })
  await page.goto('/')
  await dismissDisclosureIfShown(page)
  await page.waitForLoadState('networkidle')
  expect(favicon).toEqual([])
})

test('on phones the sidebar sits directly above the page with no empty band', async ({ page }) => {
  const width = page.viewportSize()?.width ?? 0
  test.skip(width > 900, 'phone layout only')
  await page.goto('/')
  await dismissDisclosureIfShown(page)
  const gap = await page.evaluate(() => {
    const sidebar = document.querySelector('.sidebar')?.getBoundingClientRect()
    const main = document.querySelector('.main')?.getBoundingClientRect()
    return sidebar && main ? main.top - sidebar.bottom : Number.NaN
  })
  expect(gap).toBeGreaterThanOrEqual(0)
  expect(gap).toBeLessThanOrEqual(16)
})

test('a Job page with long CJK text does not scroll sideways at 320 px', async ({ page, request }) => {
  const long = '這是一段很長的中文描述，用來檢查在窄視窗下文字是否能夠正常換行而不會令版面溢出。'.repeat(12)
  const created = await request.post('/api/v1/jobs', {
    data: { rawText: `Analyst role\n${long}\nSQL required.`, fields: { title: 'Narrow CJK check' } },
  })
  expect(created.ok()).toBeTruthy()
  const { job } = (await created.json()) as { job: { id: string } }
  await page.setViewportSize({ width: 320, height: 800 })
  for (const path of [`/jobs/${job.id}`, `/jobs/${job.id}?locale=en-XA`]) {
    await page.goto(path)
    await dismissDisclosureIfShown(page)
    await expect(page.getByRole('heading', { level: 1, name: 'Narrow CJK check' })).toBeVisible()
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    )
    expect(overflow, path).toBeLessThanOrEqual(0)
  }
})

test('no horizontal overflow and an empty bottom-right corner', async ({ page }) => {
  for (const path of ['/', '/?locale=en-XA', '/evidence']) {
    await page.goto(path)
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
    )
    expect(overflow, path).toBe(false)
    const cornerTags = await page.evaluate(() =>
      document
        .elementsFromPoint(window.innerWidth - 2, window.innerHeight - 2)
        .map((element) => element.tagName),
    )
    expect(cornerTags, path).not.toContain('BUTTON')
    expect(cornerTags, path).not.toContain('A')
  }
})
