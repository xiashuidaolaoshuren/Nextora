import { expect, test, type Page } from '@playwright/test'

// T10-F browser smoke: the real backend and database, with only the external model provider faked. Save a
// mixed-language Job (no call), extract it explicitly after the disclosure, follow a verified quote into the
// unchanged original text, see an unverified quote without a highlight, and correct a field by hand. Synthetic data only.

const AD_LINES = [
  '初級數據分析員 Junior Data Analyst',
  'Kai Tak Analytics Ltd 招聘 · 觀塘 Kwun Tong',
  '要求 Requirements:',
  '- SQL and Python for data analysis',
  '- 良好英語 Good written English 📊',
  'Apply by 2026-12-31',
]
// CRLF on purpose: server spans are offsets into this exact text.
const AD = AD_LINES.join('\r\n')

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

async function providerCalls(page: Page): Promise<number> {
  const res = await page.request.get('/test-only/provider-calls')
  expect(res.ok()).toBeTruthy()
  return ((await res.json()) as { count: number }).count
}

test('a mixed-language Job is extracted on request, quotes lead to the original text, and corrections stay', async ({
  page,
}) => {
  await skipDisclosure(page)
  const status = (await (await page.request.get('/api/v1/workspace')).json()) as {
    model: { available: boolean; provider: string; model: string }
  }
  expect(status.model.available).toBe(true)

  // 1. Saving the pasted text makes no provider call.
  const callsBefore = await providerCalls(page)
  const created = await page.request.post('/api/v1/jobs', { data: { rawText: AD } })
  expect(created.ok()).toBeTruthy()
  const jobId = ((await created.json()) as { job: { id: string } }).job.id
  expect(await providerCalls(page)).toBe(callsBefore)

  // 2. Opening the Job and the disclosure sends nothing; only Send does.
  await page.goto(`/jobs/${jobId}`)
  const original = page.locator('#orig-text')
  for (const line of AD_LINES) {
    await expect(original).toContainText(line)
  }
  await page.getByRole('button', { name: `Extract fields with ${status.model.provider}` }).click()
  const dialog = page.getByRole('dialog', { name: 'Extract fields from this job' })
  await expect(dialog).toContainText(`the saved job text to ${status.model.provider}, model ${status.model.model}`)
  expect(await providerCalls(page)).toBe(callsBefore)
  await dialog.getByRole('button', { name: `Send to ${status.model.provider}` }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByText('Fields were extracted. Check each one below.')).toBeVisible()
  expect(await providerCalls(page)).toBe(callsBefore + 1)

  // 3. An extracted field shows its origin, and its verified quote highlights exactly that text.
  const title = page.locator('#field-title')
  await expect(title).toContainText('Junior Data Analyst')
  await expect(title).toContainText('Extracted')
  await title.getByRole('button', { name: 'Show Title quote in the original text' }).click()
  const highlighted = page.locator('mark.quote.is-hl')
  await expect(highlighted).toHaveText('Junior Data Analyst')
  await expect(highlighted).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(page.locator('mark.quote.is-hl')).toHaveCount(0)
  // Focus goes back to the quote control, so the next Tab stays in the field.
  await expect(title.getByRole('button', { name: 'Show Title quote in the original text' })).toBeFocused()

  // 4. A quote that is not verbatim in the ad is shown as not found, with no quote button and no highlight.
  const employment = page.locator('#field-employmentType')
  await expect(employment).toContainText('Not found in the original text')
  await expect(employment.getByRole('button', { name: /quote in the original text/ })).toHaveCount(0)

  // The written-English line cannot be checked as it stands, so it stays a suggestion until the Candidate uses it.
  const eligibility = page.getByRole('region', { name: 'Eligibility' })
  await expect(eligibility).toContainText('Suggested from the ad. Not checked until you confirm it.')
  await eligibility.getByRole('button', { name: 'Use suggestion: 良好英語 Good written English' }).click()
  const form = page.getByRole('group', { name: 'Add this condition' })
  await expect(form.getByLabel('Language', { exact: true })).toBeFocused()
  await form.getByLabel('Language', { exact: true }).fill('english')
  await form.getByLabel('Level', { exact: true }).selectOption('fluent')
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)
  expect(overflow).toBeLessThanOrEqual(0)
  await page.screenshot({ path: test.info().outputPath('suggestion-form.png'), fullPage: true })
  await form.getByRole('button', { name: 'Add condition' }).click()
  await expect(form).toBeHidden()
  await expect(eligibility).not.toContainText('Suggested from the ad.')
  await expect(eligibility).toContainText('Language · english')
  expect(await providerCalls(page)).toBe(callsBefore + 1)

  // 5. A manual correction is kept and marked as the Candidate's edit.
  await title.getByRole('button', { name: 'Edit Title' }).click()
  await title.getByLabel('Title', { exact: true }).fill('Graduate Data Analyst')
  await title.getByLabel('Title', { exact: true }).press('Enter')
  await expect(title).toContainText('Graduate Data Analyst')
  await expect(title).toContainText('You edited')

  // 6. The original text is still exactly what was saved, and nothing else was sent.
  const stored = (await (await page.request.get(`/api/v1/jobs/${jobId}`)).json()) as { rawText: string }
  expect(stored.rawText).toBe(AD)
  expect(await providerCalls(page)).toBe(callsBefore + 1)
})
