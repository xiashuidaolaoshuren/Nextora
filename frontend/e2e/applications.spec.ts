import { expect, test, type Page } from '@playwright/test'

// Requires the real backend (no model key). Creates its own Jobs and attempts through the API and the UI.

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

async function createJob(page: Page, fields: Record<string, unknown>): Promise<string> {
  const res = await page.request.post('/api/v1/jobs', { data: { fields } })
  expect(res.ok()).toBeTruthy()
  const body = (await res.json()) as { job: { id: string } }
  return body.job.id
}

async function createAttempt(page: Page, jobId: string): Promise<string> {
  const res = await page.request.post('/api/v1/applications', { data: { jobId } })
  expect(res.status()).toBe(201)
  return ((await res.json()) as { id: string }).id
}

async function eventCount(page: Page, applicationId: string): Promise<number> {
  const res = await page.request.get(`/api/v1/applications/${applicationId}/events`)
  expect(res.ok()).toBeTruthy()
  return ((await res.json()) as unknown[]).length
}

test('an attempt started from a Job page records each status change once, with its history', async ({ page }) => {
  const jobId = await createJob(page, { title: 'Attempt role', hiringCompany: 'Acme', deadline: '2020-01-01' })
  await skipDisclosure(page)
  await page.goto(`/jobs/${jobId}`)
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'Start an application' }).click()
  const sheet = page.getByRole('dialog', { name: 'Attempt role' })
  await expect(sheet).toBeVisible()
  await expect(sheet).toContainText('overdue by')

  await sheet.getByRole('button', { name: 'Interviewing' }).click()
  await sheet.getByLabel('Note for this change (optional)').fill('Invited to a call')
  await sheet.getByRole('button', { name: 'Save status change' }).click()

  const history = sheet.getByRole('list', { name: 'History' })
  await expect(history).toContainText('Saved to Interviewing')
  await expect(history).toContainText('Invited to a call')
  await expect(history.getByRole('listitem')).toHaveCount(2)
})

test('moving an attempt to Applied needs explicit confirmation and is recorded once', async ({ page }) => {
  const jobId = await createJob(page, { title: 'Applied role', hiringCompany: 'Beta' })
  const applicationId = await createAttempt(page, jobId)
  await skipDisclosure(page)
  await page.goto(`/applications/${applicationId}`)
  await dismissDisclosureIfShown(page)

  const sheet = page.getByRole('dialog', { name: 'Applied role' })
  await sheet.getByRole('button', { name: 'Applied' }).click()
  await sheet.getByRole('button', { name: 'Save status change' }).click()

  const confirm = page.getByRole('dialog', { name: 'Mark as applied?' })
  await expect(confirm).toBeVisible()
  expect(await eventCount(page, applicationId)).toBe(0)

  await confirm.getByRole('button', { name: 'Confirm applied' }).click()
  await expect(sheet.getByRole('list', { name: 'History' })).toContainText('Saved to Applied')
  expect(await eventCount(page, applicationId)).toBe(1)
})

test('a change made from an out-of-date view is not applied and the current status is shown', async ({ page }) => {
  const jobId = await createJob(page, { title: 'Stale role', hiringCompany: 'Gamma' })
  const applicationId = await createAttempt(page, jobId)
  await skipDisclosure(page)
  await page.goto(`/applications/${applicationId}`)
  await dismissDisclosureIfShown(page)
  const sheet = page.getByRole('dialog', { name: 'Stale role' })
  await expect(sheet).toBeVisible()

  // Another window changes the status after this view loaded.
  const other = await page.request.post(`/api/v1/applications/${applicationId}/status-actions`, {
    data: { actionId: crypto.randomUUID(), expectedStatusRevision: 0, toStatus: 'offer' },
  })
  expect(other.ok()).toBeTruthy()

  await sheet.getByRole('button', { name: 'Rejected' }).click()
  await sheet.getByRole('button', { name: 'Save status change' }).click()

  await expect(sheet.getByRole('alert')).toContainText('This changed to Offer elsewhere')
  await expect(sheet.getByRole('alert')).toContainText('No change was made.')
  expect(await eventCount(page, applicationId)).toBe(1)
  // The history shows the change made elsewhere, so the current status is explained rather than unexplained.
  await expect(sheet.getByRole('list', { name: 'History' })).toContainText('Saved to Offer')
})

test('a lost response is retried unchanged and reported as already done, with one event', async ({ page }) => {
  const jobId = await createJob(page, { title: 'Retry role', hiringCompany: 'Delta' })
  const applicationId = await createAttempt(page, jobId)

  // The first send reaches the server and is recorded, but its response is lost on the way back.
  let first = true
  await page.route(`**/api/v1/applications/${applicationId}/status-actions`, async (route) => {
    if (first) {
      first = false
      await route.fetch()
      await route.abort()
      return
    }
    await route.continue()
  })

  await skipDisclosure(page)

  await page.goto(`/applications/${applicationId}`)
  await dismissDisclosureIfShown(page)
  const sheet = page.getByRole('dialog', { name: 'Retry role' })
  await sheet.getByRole('button', { name: 'Rejected' }).click()
  await sheet.getByRole('button', { name: 'Save status change' }).click()

  await sheet.getByRole('button', { name: 'Try again' }).click()
  await expect(sheet.getByRole('status')).toContainText('Already done. Current status: Rejected.')
  expect(await eventCount(page, applicationId)).toBe(1)
})

test('a second attempt for the same Job is kept alongside the first', async ({ page }) => {
  const jobId = await createJob(page, { title: 'Repeat role', hiringCompany: 'Epsilon' })
  await skipDisclosure(page)
  await page.goto(`/jobs/${jobId}`)
  await dismissDisclosureIfShown(page)

  await page.getByRole('button', { name: 'Start an application' }).click()
  await expect(page.getByRole('dialog', { name: 'Repeat role' })).toBeVisible()

  await skipDisclosure(page)

  await page.goto(`/jobs/${jobId}`)
  await page.getByRole('button', { name: 'Start an application' }).click()
  await expect(page.getByRole('dialog', { name: 'Repeat role' })).toBeVisible()

  const res = await page.request.get('/api/v1/applications')
  const forJob = ((await res.json()) as { jobId: string }[]).filter((app) => app.jobId === jobId)
  expect(forJob).toHaveLength(2)
})
