import { readFile } from 'node:fs/promises'
import { expect, test } from '@playwright/test'
import { readZip, skipDisclosure, watchExternalRequests } from './support/workspace'

// Release acceptance with no model: the Slice 1 and Slice 2 exits, and the parts of Slice 5 that change nothing.
// Requires the real backend with no model key. It never deletes the workspace, so it is safe on a kept database.

let graduationDates: unknown = null

test.beforeAll(async ({ request }) => {
  const profile = (await (await request.get('/api/v1/profile')).json()) as { graduationDates?: unknown }
  graduationDates = profile.graduationDates ?? null
})

test.afterAll(async ({ request }) => {
  await request.patch('/api/v1/profile', { data: { graduationDates } })
})

test('a pasted Job is corrected and tracked to Applied, and an out-of-date tab changes nothing', async ({
  page,
  context,
  baseURL,
}, testInfo) => {
  const external = watchExternalRequests(context, baseURL)
  const runId = `${testInfo.project.name}-${Date.now()}`
  const ad = `Release analyst 分析員 ${runId}\n\n  負責整理每週銷售報表。\nApply with your CV.`
  const title = `Release analyst ${runId}`
  await skipDisclosure(page)

  // 1. Paste and save. A repeat is offered the saved Job, and can still be saved.
  const paste = async () => {
    await page.goto('/')
    await page.getByRole('button', { name: 'New job' }).first().click()
    await page.getByRole('textbox', { name: 'Job text (required)' }).fill(ad)
    await page.getByRole('button', { name: 'Save job' }).click()
  }
  await paste()
  await expect(page.getByRole('heading', { name: 'Original text' })).toBeVisible()
  const jobUrl = new URL(page.url()).pathname
  await paste()
  await expect(page.getByRole('alert')).toContainText('Looks identical to')
  await page.getByRole('button', { name: 'Open it' }).click()
  await expect(page).toHaveURL(new RegExp(`${jobUrl}$`))

  // 2. Correct a field beside the unchanged original. Another tab sees the correction.
  const field = page.locator('#field-title')
  await field.getByRole('button', { name: 'Edit Title' }).click()
  await field.getByLabel('Title', { exact: true }).fill(title)
  await field.getByLabel('Title', { exact: true }).press('Enter')
  await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible()
  expect(await page.locator('.orig-text p').allTextContents()).toEqual(ad.split('\n'))

  // 3. Two separate attempts at the same Job.
  await page.getByRole('button', { name: 'Start an application' }).click()
  const sheet = page.getByRole('dialog', { name: title })
  await expect(sheet).toBeVisible()
  await page.goto(jobUrl)
  await page.getByRole('button', { name: 'Start an application' }).click()
  await expect(sheet).toBeVisible()
  await expect(page).toHaveURL(/\/applications\/[0-9a-f-]+$/)
  const attemptUrl = new URL(page.url()).pathname
  const attempts = (await (await page.request.get('/api/v1/applications')).json()) as { job: { title?: string } }[]
  expect(attempts.filter((attempt) => attempt.job.title === title)).toHaveLength(2)

  const other = await context.newPage()
  await other.goto(attemptUrl)
  const otherSheet = other.getByRole('dialog', { name: title })
  await expect(otherSheet.getByLabel('CV you submitted')).toHaveValue('')

  // 4. A direct move to Applied needs approval and is recorded once.
  await sheet.getByRole('button', { name: 'Applied' }).click()
  await sheet.getByRole('button', { name: 'Save status change' }).click()
  await page.getByRole('dialog', { name: 'Mark as applied?' }).getByRole('button', { name: 'Confirm applied' }).click()
  await expect(sheet.getByRole('list', { name: 'History' })).toContainText('Saved to Applied')

  // 5. The other tab still shows Saved, so its change is refused and it shows what happened.
  await otherSheet.getByRole('button', { name: 'Withdrawn' }).click()
  await otherSheet.getByRole('button', { name: 'Save status change' }).click()
  await expect(otherSheet.getByRole('alert')).toContainText('This changed to Applied elsewhere')
  await expect(otherSheet.getByRole('list', { name: 'History' })).toContainText('Saved to Applied')
  const events = await page.request.get(`/api/v1${attemptUrl}/events`)
  expect(await events.json()).toHaveLength(1)

  expect(external).toEqual([])
})

test('a graduate Job names the date it was assessed on, and an expected degree stays Unknown', async ({
  page,
  context,
  baseURL,
  request,
}, testInfo) => {
  const external = watchExternalRequests(context, baseURL)
  await request.patch('/api/v1/profile', { data: { graduationDates: null } })
  const created = await request.post('/api/v1/jobs', {
    data: {
      rawText: `Graduate trainee ${testInfo.project.name}-${Date.now()}\n須於過去兩年內畢業。`,
      fields: { title: 'Graduate trainee', hiringCompany: 'Fictional Harbour Ltd', experienceLevel: 'entry' },
    },
  })
  expect(created.status()).toBe(201)
  const jobId = ((await created.json()) as { job: { id: string } }).job.id
  await skipDisclosure(page)
  await page.goto(`/jobs/${jobId}`)
  await page.getByRole('spinbutton', { name: 'Months', exact: true }).fill('24')
  await page.getByRole('combobox', { name: 'Degree level' }).selectOption('bachelor')
  const added = page.waitForResponse(
    (res) => res.request().method() === 'PATCH' && res.url().endsWith(`/jobs/${jobId}`),
  )
  await page.getByRole('button', { name: 'Add graduation condition' }).click()
  expect((await added).ok()).toBeTruthy()

  const row = page
    .getByRole('region', { name: 'Eligibility' })
    .getByRole('listitem')
    .filter({ has: page.getByRole('heading', { name: 'Graduation' }) })
  await expect(row.getByText('Unknown', { exact: true })).toBeVisible()
  await expect(row).toContainText('Graduated within the last 24 months')
  await row.getByRole('link', { name: 'Add your graduation date' }).click()

  // A completed degree inside the window passes, and the page says which date it was measured from.
  await page.getByRole('button', { name: 'Add degree' }).click()
  await page.getByLabel('Degree level').selectOption('bachelor')
  await page.getByRole('combobox', { name: 'Month' }).selectOption('06')
  await page.getByRole('combobox', { name: 'Year' }).selectOption(String(new Date().getFullYear() - 1))
  const saved = page.waitForResponse((res) => res.request().method() === 'PATCH' && res.url().endsWith('/profile'))
  await page.getByRole('button', { name: 'Completed', exact: true }).click()
  expect((await saved).ok()).toBeTruthy()
  await page.goto(`/jobs/${jobId}`)
  await expect(row.getByText('Meets · advisory')).toBeVisible()
  await expect(row).toContainText(/Assessed as of .+\. The job gives no reference date\./)
  const match = (await (await request.get(`/api/v1/jobs/${jobId}/match`)).json()) as { assessmentDate: string }
  expect(match.assessmentDate).toBe(new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Hong_Kong' }))

  // The same date as expected is not a completed degree, and never becomes a pass or a conflict by inference.
  await page.goto('/profile')
  const changed = page.waitForResponse((res) => res.request().method() === 'PATCH' && res.url().endsWith('/profile'))
  await page.getByRole('button', { name: 'Expected', exact: true }).click()
  expect((await changed).ok()).toBeTruthy()
  await page.goto(`/jobs/${jobId}`)
  await expect(row.getByText('Unknown', { exact: true })).toBeVisible()
  await expect(row).toContainText('The job asks for a completed degree, and yours is expected.')

  // Preferences stay separate and are never pass or conflict. The Job can still be tracked.
  const preferences = page.getByRole('region', { name: 'Preferences' })
  await expect(preferences).toContainText('Preferences never count for or against a job.')
  await expect(preferences.getByText(/Conflict|Meets/)).toHaveCount(0)
  await page.getByRole('button', { name: 'Start an application' }).click()
  await expect(page.getByRole('dialog', { name: 'Graduate trainee' })).toBeVisible()
  expect(external).toEqual([])
})

test('Settings downloads a readable ZIP, and cancelling delete-all removes nothing', async ({ page, request }) => {
  const rawText = `Export check 匯出測試 ${Date.now()}-${Math.floor(Math.random() * 1e6)}\nOriginal line two.`
  const created = await request.post('/api/v1/jobs', { data: { rawText } })
  const jobId = ((await created.json()) as { job: { id: string } }).job.id
  await skipDisclosure(page)
  await page.goto('/')
  await page.getByRole('link', { name: 'Settings' }).click()
  await expect(page.getByText('It cannot be imported or used to restore your data in Nextora.')).toBeVisible()

  const downloading = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Download ZIP' }).click()
  const download = await downloading
  expect(download.suggestedFilename()).toBe('nextora-workspace-v1.zip')
  const entries = readZip(await readFile(await download.path()))
  const jobs = JSON.parse(entries.get('jobs.json')?.toString('utf8') ?? '[]') as { id: string; rawText: string }[]
  expect(jobs.find((job) => job.id === jobId)?.rawText).toBe(rawText)

  const open = page.getByRole('button', { name: 'Delete all local data…' })
  await open.click()
  const dialog = page.getByRole('dialog', { name: 'Delete all local data?' })
  await expect(dialog).toContainText('A ZIP you already downloaded is not affected.')
  await expect(dialog).toContainText('Data already sent to an AI provider cannot be retracted by this app.')
  await expect(dialog.getByRole('button', { name: 'Delete everything' })).toBeDisabled()
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  await expect(dialog).toBeHidden()
  await expect(open).toBeFocused()
  expect((await request.get(`/api/v1/jobs/${jobId}`)).ok()).toBeTruthy()
})
