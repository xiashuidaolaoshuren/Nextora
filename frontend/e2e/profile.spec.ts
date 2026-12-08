import { expect, test } from '@playwright/test'

// Requires the real backend with no model key. This spec changes Profile lists, so it restores them after.

const PROFILE_FIELDS = ['languages', 'graduationDates'] as const
let snapshot: Record<string, unknown> = {}

test.beforeAll(async ({ request }) => {
  const res = await request.get('/api/v1/profile')
  const profile = (await res.json()) as Record<string, unknown>
  snapshot = Object.fromEntries(PROFILE_FIELDS.map((field) => [field, profile[field] ?? null]))
  await request.patch('/api/v1/profile', { data: { languages: [], graduationDates: [] } })
})

test.afterAll(async ({ request }) => {
  await request.patch('/api/v1/profile', { data: snapshot })
})

test('an other language added after choosing its level survives a reload', async ({ page }) => {
  await page.goto('/profile')

  await page.getByLabel('Other language level').selectOption('basic')
  await page.getByLabel('Other language', { exact: true }).fill('Japanese')
  await page.getByRole('button', { name: 'Add language' }).click()
  await expect(page.getByText('Japanese: Basic')).toBeVisible()

  await page.reload()
  await expect(page.getByText('Japanese: Basic')).toBeVisible()

  await page.getByRole('button', { name: 'Remove Japanese' }).click()
  await expect(page.getByText('Japanese: Basic')).toBeHidden()
})

test('a known graduation day round-trips and can be cleared to month precision', async ({ page }) => {
  await page.goto('/profile')

  await page.getByRole('button', { name: 'Add degree' }).click()
  await page.getByLabel('Degree level').selectOption('master')
  await page.getByLabel('Month', { exact: true }).selectOption('06')
  await page.getByLabel('Year', { exact: true }).selectOption('2027')
  await page.getByRole('group', { name: 'Completed or expected' }).getByRole('button', { name: 'Expected' }).click()
  await page.getByLabel('Day').selectOption('15')
  await expect(page.getByLabel('Day')).toHaveValue('15')

  await page.reload()
  await expect(page.getByLabel('Day')).toHaveValue('15')

  await page.getByLabel('Day').selectOption('')
  await page.reload()
  await expect(page.getByLabel('Day')).toHaveValue('')
})
