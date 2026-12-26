import { expect, test, type Page } from '@playwright/test'
import { activeModel, providerCalls, skipDisclosure } from './support/workspace'

// Slice 4 exit, Evidence Fit half: the real backend and database, with only the external model provider faked.
// Extraction has its own spec. Synthetic data only.

const SUPPORT = { direct: 'Direct', transferable: 'Transferable', none: 'None' } as const

async function seed(page: Page, stamp: string): Promise<string> {
  const evidence = await page.request.post('/api/v1/evidence', {
    data: {
      kind: 'skill',
      title: `SQL reporting ${stamp}`,
      description: 'Built weekly SQL sales reports. Raised sales by 20% in one year.',
    },
  })
  expect(evidence.status()).toBe(201)
  const job = await page.request.post('/api/v1/jobs', {
    data: {
      fields: { title: `Fit role ${stamp}`, hiringCompany: 'Synthetic Co' },
      requirements: [
        { text: 'Write SQL reports', priority: 'must_have' },
        { text: 'Speak at conferences', priority: 'must_have' },
        { text: 'Python scripting', priority: 'nice_to_have' },
      ],
    },
  })
  expect(job.status()).toBe(201)
  return ((await job.json()) as { job: { id: string } }).job.id
}

async function send(page: Page, provider: string, action: 'Check' | 'Refresh' | 'Retry') {
  await page.getByRole('button', { name: `${action} evidence fit with ${provider}` }).click()
  await page
    .getByRole('dialog', { name: 'Check evidence fit for this job' })
    .getByRole('button', { name: `Send to ${provider}` })
    .click()
}

test.afterEach(async ({ page }) => {
  await page.request.get('/test-only/fit-hold/off')
  await page.request.get('/test-only/fit-fails/off')
})

test('fit is checked on request, cites evidence, goes stale on an edit and never becomes a score', async ({ page }) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)
  const { provider, model } = await activeModel(page)
  const jobId = await seed(page, stamp)
  const before = await providerCalls(page)
  await page.goto(`/jobs/${jobId}`)
  const fit = page.getByRole('region', { name: 'Evidence fit' })
  await expect(fit.getByText('Not run yet')).toBeVisible()

  // 1. The dialog names the destination and both data categories. Opening and cancelling send nothing.
  await fit.getByRole('button', { name: `Check evidence fit with ${provider}` }).click()
  const dialog = page.getByRole('dialog', { name: 'Check evidence fit for this job' })
  await expect(dialog).toContainText(
    `This sends the job's requirements and your confirmed evidence to ${provider}, model ${model}.`,
  )
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  expect(await providerCalls(page)).toBe(before)

  // 2. One call. Must-haves come first, each row has its own support state, and nothing is totalled.
  await send(page, provider, 'Check')
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()
  expect(await providerCalls(page)).toBe(before + 1)
  const rows = fit.getByRole('listitem')
  await expect(rows).toHaveCount(3)
  await expect(rows.nth(0)).toContainText('Write SQL reports')
  await expect(rows.nth(1)).toContainText('Speak at conferences')
  await expect(rows.nth(2)).toContainText('Python scripting')
  // Requirements are sent in ID order, so which one the fake calls direct varies. Each row must match its own mapping.
  const job = (await (await page.request.get(`/api/v1/jobs/${jobId}`)).json()) as {
    requirements: { id: string; text: string }[]
  }
  const match = (await (await page.request.get(`/api/v1/jobs/${jobId}/match`)).json()) as {
    fit: { mappings: { requirementId: string; support: keyof typeof SUPPORT }[] }
  }
  expect(match.fit.mappings.map((mapping) => mapping.support).sort()).toEqual(['direct', 'none', 'transferable'])
  for (const { requirementId, support } of match.fit.mappings) {
    const text = job.requirements.find((requirement) => requirement.id === requirementId)?.text ?? ''
    await expect(rows.filter({ hasText: text }).getByText(SUPPORT[support], { exact: true })).toBeVisible()
  }
  const fitText = await fit.innerText()
  expect(fitText).toContain('Raised sales by 20% in one year.')
  expect(fitText).not.toMatch(/\b(?:fit\s+)?score\b|\bband\b|\d+\s*\/\s*\d+/i)

  // 3. A citation opens the Evidence Item it names.
  const citation = rows.filter({ has: page.getByText('Direct', { exact: true }) }).getByRole('link')
  const cited = await citation.innerText()
  await citation.click()
  await expect(page).toHaveURL(/\/evidence\/[0-9a-f-]+$/)
  await expect(page.getByRole('heading', { name: cited })).toBeVisible()

  // 4. New confirmed evidence makes the result stale. It is not shown as current and nothing is sent again.
  await page.request.post('/api/v1/evidence', {
    data: { kind: 'project', title: `Second item ${stamp}`, description: 'Another synthetic claim.' },
  })
  await page.goto(`/jobs/${jobId}`)
  await expect(fit.getByText('Stale: these results are not current')).toBeVisible()
  await expect(fit.getByText('Your confirmed evidence changed.')).toBeVisible()
  await expect(fit.getByText('Direct', { exact: true })).toHaveCount(0)
  expect(await providerCalls(page)).toBe(before + 1)
})

test('a deliberate refresh after a completed check uses a new grant and calls the provider again', async ({ page }) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)
  const { provider } = await activeModel(page)
  const jobId = await seed(page, stamp)
  await page.goto(`/jobs/${jobId}`)
  const fit = page.getByRole('region', { name: 'Evidence fit' })

  await send(page, provider, 'Check')
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()
  const afterFirst = await providerCalls(page)

  await send(page, provider, 'Refresh')
  await expect.poll(() => providerCalls(page)).toBe(afterFirst + 1)
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()

  // A third deliberate refresh is another fresh action rather than a replay of the second.
  await send(page, provider, 'Refresh')
  await expect.poll(() => providerCalls(page)).toBe(afterFirst + 2)
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()
})

test('a reply that arrives after the inputs changed is not applied and not asked for again', async ({ page }) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)
  const { provider } = await activeModel(page)
  const jobId = await seed(page, stamp)
  const before = await providerCalls(page)
  await page.goto(`/jobs/${jobId}`)
  const fit = page.getByRole('region', { name: 'Evidence fit' })

  await page.request.get('/test-only/fit-hold/on')
  await send(page, provider, 'Check')
  await expect.poll(() => providerCalls(page)).toBe(before + 1)
  const edit = await page.request.patch(`/api/v1/jobs/${jobId}`, {
    data: { requirements: [{ text: 'Write quarterly forecasts', priority: 'must_have' }] },
  })
  expect(edit.ok()).toBeTruthy()
  await page.request.get('/test-only/fit-hold/off')

  await expect(page.getByText('The requirements or your confirmed evidence changed while this check ran.')).toBeVisible()
  await page.reload()
  await expect(fit).toBeVisible()
  await expect(fit.getByText('Current', { exact: true })).toHaveCount(0)
  await expect(fit.getByText('Direct', { exact: true })).toHaveCount(0)
  expect(await providerCalls(page)).toBe(before + 1)
})

test('an unusable reply is Unable to assess, never None, and the earlier result is dated', async ({ page }) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)
  const { provider } = await activeModel(page)
  const jobId = await seed(page, stamp)
  await page.goto(`/jobs/${jobId}`)
  const fit = page.getByRole('region', { name: 'Evidence fit' })
  await send(page, provider, 'Check')
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()

  await page.request.get('/test-only/fit-fails/on')
  const before = await providerCalls(page)
  await send(page, provider, 'Refresh')
  await expect(fit.getByText('Nothing could be assessed')).toBeVisible({ timeout: 20_000 })
  // One attempt and at most two retries inside the one approved action.
  expect((await providerCalls(page)) - before).toBe(3)
  const previous = fit.getByRole('region', { name: /^Previous result, checked .+ Not current\.$/ })
  await expect(previous.getByText('Direct', { exact: true })).toBeVisible()

  // The Candidate can retry once the provider answers again.
  await page.request.get('/test-only/fit-fails/off')
  await send(page, provider, 'Retry')
  await expect(fit.getByText('Current', { exact: true })).toBeVisible()
})
