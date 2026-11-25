import { expect, test } from '@playwright/test'

async function dismissDisclosureIfShown(page: import('@playwright/test').Page) {
  const dismiss = page.getByRole('button', { name: 'Got it' })
  if (await dismiss.isVisible().catch(() => false)) {
    await dismiss.click()
  }
}

test('client routes reload as the shell, not a 404', async ({ page }) => {
  for (const [path, heading] of [
    ['/', 'Jobs'],
    ['/jobs/1', 'Jobs'],
    ['/applications', 'Applications'],
    ['/evidence', 'Evidence'],
    ['/cvs', 'CVs'],
    ['/profile', 'Profile'],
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
  await expect(page.getByRole('heading', { level: 1, name: 'Jobs' })).toBeVisible()
})

test('model status is truthful with no provider key', async ({ page }) => {
  await page.goto('/')
  await expect(
    page.getByText('Stored on this computer · No model: AI actions are off, everything else works.'),
  ).toBeVisible()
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
