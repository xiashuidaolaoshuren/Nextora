import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

// Requires the real backend with no model key. This spec changes Candidate Profile facts, so it snapshots
// them first and restores them in afterAll, including after a failed test.

const PROFILE_FIELDS = ['hongKongPermanentResident', 'workPermission', 'languages', 'fullTimeExperienceMonths'] as const
let snapshot: Record<string, unknown> = {}

test.beforeAll(async ({ request }) => {
  const res = await request.get('/api/v1/profile')
  const profile = (await res.json()) as Record<string, unknown>
  snapshot = Object.fromEntries(PROFILE_FIELDS.map((field) => [field, profile[field] ?? null]))
  // Clear only the facts this spec answers, so the two work-rights checks start Unknown and Conflict.
  await request.patch('/api/v1/profile', {
    data: { workPermission: null, hongKongPermanentResident: false },
  })
})

test.afterAll(async ({ request }) => {
  await request.patch('/api/v1/profile', { data: snapshot })
})

// Fictional Job with typed conditions saved through the API. Plain paste text is not assessed.
async function seedJob(request: APIRequestContext, runId: string): Promise<string> {
  const res = await request.post('/api/v1/jobs', {
    data: {
      rawText: `Graduate analyst ${runId}\n須為全職工作經驗不超過兩年的應屆畢業生.`,
      fields: { title: `Graduate analyst ${runId}`, hiringCompany: 'Example Analytics Ltd' },
      workRightsRestrictions: [
        { kind: 'permanent_residency', timing: 'current' },
        { kind: 'work_permission', timing: 'current' },
      ],
    },
  })
  expect(res.ok()).toBeTruthy()
  const body = (await res.json()) as { job: { id: string } }
  return body.job.id
}

// The disclosure is dismissed in this browser's storage so it cannot cover the page.
async function skipDisclosure(page: Page, request: APIRequestContext) {
  const res = await request.get('/api/v1/workspace')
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

test('an Unknown work-permission check is answered in place and becomes a pass', async ({ page, request }, testInfo) => {
  const jobId = await seedJob(request, `${testInfo.project.name}-${Date.now()}`)
  await skipDisclosure(page, request)
  await page.goto(`/jobs/${jobId}`)

  const eligibility = page.getByRole('region', { name: 'Eligibility' })
  await expect(eligibility.getByText('Advisory. Not legal advice or a hiring decision.')).toBeVisible()
  // Each stated condition is its own row: a residency conflict sits beside an unknown permission.
  const rows = eligibility.getByRole('listitem')
  await expect(rows.nth(0).getByText('Conflict', { exact: true })).toBeVisible()
  await expect(rows.nth(1).getByText('Unknown', { exact: true })).toBeVisible()

  await rows.nth(1).getByRole('button', { name: 'Yes, without restrictions' }).click()

  await expect(rows.nth(0).getByText('Conflict', { exact: true })).toBeVisible()
  await expect(rows.nth(1).getByText('Meets · advisory')).toBeVisible()
  await expect(page.getByRole('region', { name: 'Preferences' })).toBeVisible()

  const listed = await request.get('/api/v1/jobs')
  const entries = (await listed.json()) as Array<{
    id: string
    eligibilitySummary: { conflictCount: number; unknownCount: number }
  }>
  const entry = entries.find((item) => item.id === jobId)
  expect(entry?.eligibilitySummary.conflictCount).toBe(1)
  expect(entry?.eligibilitySummary.unknownCount).toBe(3)

  const tracked = await request.post('/api/v1/applications', { data: { jobId } })
  expect(tracked.ok()).toBeTruthy()
})
