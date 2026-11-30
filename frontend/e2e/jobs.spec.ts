import { expect, test, type Page } from '@playwright/test'

// Requires the real backend (no model key). The database persists between runs, so each run pastes
// text no earlier run saved; otherwise the first save would already be a duplicate.

function pastedText(runId: string) {
  return `Data analyst (分析員) ${runId}\n\n  Keep this indent.\n招聘：數據分析團隊`
}

// The disclosure is dismissed in this browser's storage. Seeding that before a page loads keeps it from
// appearing; on a phone-width screen an open sheet would otherwise cover its button.
async function skipDisclosure(page: Page) {
  const res = await page.request.get('/api/v1/workspace')
  const { disclosureVersion } = (await res.json()) as { disclosureVersion: number }
  await page.addInitScript(
    ([key, version]) => {
      try {
        globalThis.localStorage.setItem(key, version)
      } catch {
        // Storage can be blocked; the banner then shows as before.
      }
    },
    ['nextora.disclosure.dismissedVersion', String(disclosureVersion)] as const,
  )
}

async function dismissDisclosureIfShown(page: Page) {
  const dismiss = page.getByRole('button', { name: 'Got it' })
  if (await dismiss.isVisible().catch(() => false)) {
    await dismiss.click()
  }
}

test('pasted text is saved unchanged, and a repeat warns without blocking', async ({ page }, testInfo) => {
  const PASTED = pastedText(`${testInfo.project.name}-${Date.now()}`)
  await skipDisclosure(page)
  await page.goto('/jobs')
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('textbox', { name: 'Job text (required)' }).fill(PASTED)
  await page.getByRole('button', { name: 'Save job' }).click()

  const original = page.getByRole('heading', { name: 'Original text' }).locator('xpath=ancestor::section[1]')
  await expect(original).toBeVisible()
  expect(await original.locator('.orig-text p').allTextContents()).toEqual(PASTED.split('\n'))

  await skipDisclosure(page)

  await page.goto('/jobs')
  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('textbox', { name: 'Job text (required)' }).fill(PASTED)
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByRole('alert')).toContainText('Looks identical to')
  await page.getByRole('button', { name: 'Save anyway' }).click()
  await expect(page.getByRole('heading', { name: 'Original text' })).toBeVisible()
})

test('a manually entered Job can be removed after confirmation', async ({ page }) => {
  await skipDisclosure(page)
  await page.goto('/jobs')
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('button', { name: 'Enter manually' }).click()
  await page.getByRole('textbox', { name: 'Job title' }).fill('Removable role')
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Removable role' })).toBeVisible()

  await page.getByRole('button', { name: 'Remove job…' }).click()
  const dialog = page.getByRole('dialog', { name: 'Remove this job?' })
  await dialog.getByRole('button', { name: 'Remove job' }).click()

  await expect(page.getByRole('button', { name: 'Removable role' })).toHaveCount(0)
})

test('a manual Job can be saved with only a company, and a blank form is refused locally', async ({ page }) => {
  await skipDisclosure(page)
  await page.goto('/jobs')
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('button', { name: 'Enter manually' }).click()
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByText('Enter at least one detail about the job')).toBeVisible()

  await page.getByRole('textbox', { name: 'Hiring company' }).fill('Zeta Company Only')
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page).toHaveURL(/\/jobs\/[0-9a-f-]{36}$/)
  await expect(page.getByText('Zeta Company Only').first()).toBeVisible()
})

test('a Job with an application cannot be removed and keeps its record', async ({ page }) => {
  await skipDisclosure(page)
  await page.goto('/jobs')
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('button', { name: 'Enter manually' }).click()
  await page.getByRole('textbox', { name: 'Job title' }).fill('Linked role')
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByRole('heading', { level: 1, name: 'Linked role' })).toBeVisible()

  const jobId = new URL(page.url()).pathname.split('/').pop() ?? ''
  const attempt = await page.request.post('/api/v1/applications', { data: { jobId } })
  expect(attempt.status()).toBe(201)

  await page.getByRole('button', { name: 'Remove job…' }).click()
  const dialog = page.getByRole('dialog', { name: 'Remove this job?' })
  await dialog.getByRole('button', { name: 'Remove job' }).click()

  await expect(page.getByRole('alert')).toContainText('This job has applications')
  await expect(page.getByRole('heading', { level: 1, name: 'Linked role' })).toBeVisible()
})
