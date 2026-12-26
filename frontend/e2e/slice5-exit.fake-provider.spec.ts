import { readFile } from 'node:fs/promises'
import { expect, test } from '@playwright/test'
import {
  activeModel,
  providerCalls,
  readZip,
  skipDisclosure,
  syntheticCv,
  watchExternalRequests,
} from './support/workspace'

// Slice 5 exit: the whole loop in the browser, then export and delete-all. The real backend and database, with only
// the external model provider faked. Delete-all runs only here, because this launcher's database is disposable.

test('a Candidate goes from a pasted Job and a CV to a tracked Application', async ({ page, context, baseURL }) => {
  test.setTimeout(90_000)
  const external = watchExternalRequests(context, baseURL)
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  const cvName = `release-${stamp}.pdf`
  const ad = [
    '初級數據分析員 Junior Data Analyst',
    'Kai Tak Analytics Ltd 招聘 · 觀塘 Kwun Tong',
    '- SQL and Python for data analysis',
    'Apply by 2026-12-31',
    `Ref ${stamp}`,
  ].join('\n')
  const { provider } = await activeModel(page)
  const before = await providerCalls(page)

  // 1. First run: the disclosure says where data lives and what deletion cannot reach. It does not block the page.
  await page.goto('/')
  await expect(page.getByText('Your data is stored on this computer.')).toBeVisible()
  await expect(page.getByText('send only what each action explains, and only after you click')).toBeVisible()
  await expect(page.getByText('It cannot remove anything an AI provider keeps under its own terms.')).toBeVisible()
  await page.getByRole('button', { name: 'Got it' }).click()

  // 2. Paste, then extract on request and correct a field.
  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('textbox', { name: 'Job text (required)' }).fill(ad)
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByRole('heading', { name: 'Original text' })).toBeVisible()
  const jobUrl = new URL(page.url()).pathname
  expect(await providerCalls(page)).toBe(before)
  await page.getByRole('button', { name: `Extract fields with ${provider}` }).click()
  await page
    .getByRole('dialog', { name: 'Extract fields from this job' })
    .getByRole('button', { name: `Send to ${provider}` })
    .click()
  await expect(page.getByText('Fields were extracted. Check each one below.')).toBeVisible()
  const title = `Data Analyst ${stamp}`
  const field = page.locator('#field-title')
  await field.getByRole('button', { name: 'Edit Title' }).click()
  await field.getByLabel('Title', { exact: true }).fill(title)
  await field.getByLabel('Title', { exact: true }).press('Enter')
  await expect(field).toContainText('You edited')

  // 3. Upload a CV, ask for suggestions, and confirm one.
  await page.getByRole('link', { name: 'CVs' }).click()
  await page
    .locator('input[type=file]')
    .setInputFiles({ name: cvName, mimeType: 'application/pdf', buffer: syntheticCv() })
  const cv = page.locator('article', { hasText: cvName })
  await expect(cv).toBeVisible()
  expect(await providerCalls(page)).toBe(before + 1)
  await cv.getByRole('button', { name: `Suggest evidence with ${provider}` }).click()
  const suggest = page.getByRole('dialog', { name: 'Suggest evidence from this CV' })
  await suggest.getByRole('button', { name: 'Send and suggest' }).click()
  await expect(suggest.getByRole('status')).toHaveText('Suggestions are waiting under To review in Evidence.')
  await suggest.getByRole('button', { name: 'Cancel' }).click()
  await page.getByRole('link', { name: 'Evidence' }).click()
  await page.getByRole('button', { name: /^To review \(/ }).click()
  await page
    .locator('article', { hasText: cvName, has: page.getByRole('heading', { name: 'Synthetic spreadsheet analysis' }) })
    .getByRole('button', { name: 'Confirm', exact: true })
    .click()

  // 4. The Job page keeps the three assessments apart, and fit cites the confirmed evidence.
  await page.goto(jobUrl)
  await expect(page.getByRole('region', { name: 'Eligibility' })).toContainText('Advisory.')
  await expect(page.getByRole('region', { name: 'Preferences' })).toBeVisible()
  const fit = page.getByRole('region', { name: 'Evidence fit' })
  await fit.getByRole('button', { name: `Check evidence fit with ${provider}` }).click()
  await page
    .getByRole('dialog', { name: 'Check evidence fit for this job' })
    .getByRole('button', { name: `Send to ${provider}` })
    .click()
  await expect(fit.getByText('Direct', { exact: true })).toBeVisible()
  expect(await providerCalls(page)).toBe(before + 3)

  // 5. Track the attempt with the CV that was sent, and mark it applied.
  await page.getByRole('button', { name: 'Start an application' }).click()
  const sheet = page.getByRole('dialog', { name: title })
  await sheet.getByLabel('CV you submitted').selectOption({ label: cvName })
  await expect(sheet.getByLabel('CV you submitted')).not.toHaveValue('')
  await sheet.getByRole('button', { name: 'Applied' }).click()
  await sheet.getByRole('button', { name: 'Save status change' }).click()
  await page.getByRole('dialog', { name: 'Mark as applied?' }).getByRole('button', { name: 'Confirm applied' }).click()
  await expect(sheet.getByRole('list', { name: 'History' })).toContainText('Saved to Applied')
  await page.goto('/applications')
  const listed = page.getByRole('table', { name: 'Applications' }).getByRole('row').filter({ hasText: title })
  await expect(listed).toContainText('Applied')
  await expect(listed).toContainText(cvName)

  expect(await providerCalls(page)).toBe(before + 3)
  expect(external).toEqual([])
})

test('the workspace is exported, then deleted in every open tab, and can be used again', async ({ page, context }) => {
  test.setTimeout(90_000)
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)
  const pdf = syntheticCv()
  const upload = await page.request.post('/api/v1/cv-versions', {
    multipart: { file: { name: `export-${stamp}.pdf`, mimeType: 'application/pdf', buffer: pdf } },
  })
  const cvId = ((await upload.json()) as { id: string }).id
  const rawText = `Export role 匯出 ${stamp}`
  await page.request.post('/api/v1/jobs', { data: { rawText, fields: { title: `Export role ${stamp}` } } })
  const calls = await providerCalls(page)

  // 1. An incomplete response is refused without a download, then a retry holds valid JSON and the unchanged CV.
  await page.goto('/settings')
  const original = await page.request.get('/api/v1/workspace/export')
  expect(original.ok()).toBeTruthy()
  const fullArchive = await original.body()
  let truncatedOnce = false
  await page.route('**/api/v1/workspace/export', async (route) => {
    if (!truncatedOnce) {
      truncatedOnce = true
      await route.fulfill({
        status: 200,
        headers: { 'Content-Type': 'application/zip', 'Cache-Control': 'no-store' },
        body: fullArchive.subarray(0, fullArchive.length - 22),
      })
      return
    }
    await route.continue()
  })
  let downloads = 0
  page.on('download', () => {
    downloads += 1
  })
  await page.getByRole('button', { name: 'Download ZIP' }).click()
  await expect(page.getByRole('alert')).toContainText(/could not be made right now/i)
  expect(downloads).toBe(0)
  const downloading = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Download ZIP' }).click()
  const entries = readZip(await readFile(await (await downloading).path()))
  const json = (name: string): unknown => JSON.parse(entries.get(name)?.toString('utf8') ?? 'null')
  const manifest = json('manifest.json') as {
    formatVersion: number
    resources: { entry: string }[]
    cvFiles: Record<string, string>
  }
  expect(manifest.formatVersion).toBe(1)
  for (const { entry } of manifest.resources) {
    expect(json(entry), entry).not.toBeNull()
  }
  expect((json('jobs.json') as { rawText: string }[]).map((job) => job.rawText)).toContain(rawText)
  expect(entries.get(manifest.cvFiles[cvId])?.equals(pdf)).toBe(true)

  // 2. A second tab is showing the Job when everything is deleted in the first.
  const other = await context.newPage()
  await other.goto('/')
  await expect(other.getByText(`Export role ${stamp}`).first()).toBeVisible()
  await page.getByRole('button', { name: 'Delete all local data…' }).click()
  const dialog = page.getByRole('dialog', { name: 'Delete all local data?' })
  await dialog.getByLabel('Type DELETE to confirm').fill('DELETE')
  await dialog.getByRole('button', { name: 'Delete everything' }).click()

  // 3. Both tabs end on the empty workspace with nothing left from before.
  await expect(page.getByText('No jobs yet')).toBeVisible({ timeout: 20_000 })
  await expect(other.getByText('No jobs yet')).toBeVisible({ timeout: 20_000 })
  await expect(other.getByText(`Export role ${stamp}`)).toHaveCount(0)
  for (const path of ['jobs', 'applications', 'evidence', 'cv-versions']) {
    expect(await (await page.request.get(`/api/v1/${path}`)).json(), path).toEqual([])
  }

  // 4. The same workspace takes a new Job straight away, and nothing was sent to a provider.
  await page.getByRole('button', { name: 'New job' }).first().click()
  await page.getByRole('textbox', { name: 'Job text (required)' }).fill(`After reset ${stamp}`)
  await page.getByRole('button', { name: 'Save job' }).click()
  await expect(page.getByRole('heading', { name: 'Original text' })).toBeVisible()
  expect(await providerCalls(page)).toBe(calls)
})
