import { expect, test, type Page } from '@playwright/test'

// Slice 3 exit: the real backend and database, with only the external model provider faked. Upload a CV (no call),
// request suggestions explicitly, edit and confirm one, pin the CV that was actually submitted, delete the CV, and
// check that the pinned history and the confirmed evidence survive. Synthetic data only.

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

// A one-page PDF with extractable text. Synthetic content only.
function syntheticCv(): Buffer {
  const text =
    'BT /F1 12 Tf 50 780 Td 16 TL (Synthetic Candidate CV) \' (Data intern, Lantau Retail, 2023) \' ' +
    '(Built weekly sales dashboards in SQL and Python for twelve stores.) \' (BSc Statistics, 2020 to 2024) \' ET'
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${text.length} >>\nstream\n${text}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ]
  let out = '%PDF-1.4\n'
  const offsets: number[] = []
  objects.forEach((body, index) => {
    offsets.push(out.length)
    out += `${index + 1} 0 obj\n${body}\nendobj\n`
  })
  const xref = out.length
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`
  out += offsets.map((offset) => `${String(offset).padStart(10, '0')} 00000 n \n`).join('')
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`
  return Buffer.from(out, 'latin1')
}

async function providerCalls(page: Page): Promise<number> {
  const res = await page.request.get('/test-only/provider-calls')
  expect(res.ok()).toBeTruthy()
  return ((await res.json()) as { count: number }).count
}

async function uploadCv(page: Page, stamp: string): Promise<{ id: string; name: string }> {
  const name = `slice3-${stamp}.pdf`
  const res = await page.request.post('/api/v1/cv-versions', {
    multipart: { file: { name, mimeType: 'application/pdf', buffer: syntheticCv() } },
  })
  expect(res.status()).toBe(201)
  const body = (await res.json()) as { id: string; extractionState: string }
  expect(body.extractionState).toBe('ready')
  return { id: body.id, name }
}

test('a CV becomes confirmed evidence and a pinned submission, and deletion keeps both', async ({ page }) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 1e6)}`
  await skipDisclosure(page)

  // 1. Upload makes no provider call: the CV is stored, and no suggestion appears yet.
  const callsBefore = await providerCalls(page)
  const cv = await uploadCv(page, stamp)
  expect(await providerCalls(page)).toBe(callsBefore)
  await page.goto('/cvs')
  const row = page.locator('article', { hasText: cv.name })
  await expect(row).toBeVisible()

  // 2. An explicit suggestion request, after the disclosure is shown and Send is pressed.
  // The provider and model come from the running workspace, which NEXTORA_E2E_PROVIDER selects at launch.
  const status = (await (await page.request.get('/api/v1/workspace')).json()) as {
    model: { available: boolean; provider: string; model: string }
  }
  expect(status.model.available).toBe(true)
  expect(status.model.provider).toBe(process.env.NEXTORA_E2E_PROVIDER === 'deepseek' ? 'DeepSeek' : 'Anthropic')
  const grants: unknown[] = []
  page.on('request', (request) => {
    if (request.method() === 'POST' && request.url().endsWith('/api/v1/confirmations')) {
      grants.push(request.postDataJSON())
    }
  })
  await row.getByRole('button', { name: `Suggest evidence with ${status.model.provider}` }).click()
  const suggest = page.getByRole('dialog', { name: 'Suggest evidence from this CV' })
  await expect(suggest).toContainText(
    `the extracted text of this CV to ${status.model.provider}, model ${status.model.model}`,
  )
  expect(await providerCalls(page)).toBe(callsBefore)
  await suggest.getByRole('button', { name: 'Send and suggest' }).click()
  await expect(suggest.getByRole('status')).toHaveText('Suggestions are waiting under To review in Evidence.')
  expect(await providerCalls(page)).toBe(callsBefore + 1)
  expect(grants).toHaveLength(1)
  expect(grants[0]).toMatchObject({
    intent: { provider: status.model.provider, model: status.model.model },
  })
  await suggest.getByRole('button', { name: 'Cancel' }).click()

  // 3. Review: edit one suggestion from this CV, then confirm the edited version.
  await page.goto('/evidence')
  await page.getByRole('button', { name: /^To review \(/ }).click()
  const suggestion = page.locator('article', {
    hasText: cv.name,
    has: page.getByRole('heading', { name: 'Synthetic spreadsheet analysis' }),
  })
  await expect(suggestion).toBeVisible()
  // Edit mode replaces the heading with a form, so the card is held by its element id from here on.
  const card = page.locator(`[id="${await suggestion.getAttribute('id')}"]`)
  await card.getByRole('button', { name: 'Edit and confirm' }).click()
  const edited = `Edited spreadsheet analysis ${stamp}`
  await card.getByLabel('Title').fill(edited)
  await card.getByRole('button', { name: 'Confirm edited version' }).click()
  await page.getByRole('button', { name: /^Confirmed \(/ }).click()
  await expect(page.locator('article', { has: page.getByRole('heading', { name: edited }) })).toContainText(
    'Used in matching',
  )

  // 4. Pin the CV that was actually submitted on an Application.
  const jobRes = await page.request.post('/api/v1/jobs', {
    data: { fields: { title: `Slice 3 role ${stamp}`, hiringCompany: 'Synthetic Co' } },
  })
  expect(jobRes.ok()).toBeTruthy()
  const jobId = ((await jobRes.json()) as { job: { id: string } }).job.id
  const appRes = await page.request.post('/api/v1/applications', { data: { jobId } })
  expect(appRes.status()).toBe(201)
  const applicationId = ((await appRes.json()) as { id: string }).id

  await page.goto(`/applications/${applicationId}`)
  const sheet = page.getByRole('dialog', { name: `Slice 3 role ${stamp}` })
  const picker = sheet.getByLabel('CV you submitted')
  await picker.selectOption(cv.id)
  await expect(picker).toHaveValue(cv.id)

  // 5. Delete the CV after the typed-name confirmation. Pending state blocks content; cleanup then finishes.
  await page.goto('/cvs')
  await page.locator('article', { hasText: cv.name }).getByRole('button', { name: 'Delete permanently…' }).click()
  const deleting = page.getByRole('dialog', { name: /permanently/i })
  await expect(deleting).toContainText('Evidence you already confirmed from it is kept.')
  await deleting.getByLabel('Type the CV name to confirm').fill(cv.name)
  await deleting.getByRole('button', { name: 'Delete permanently' }).click()
  await expect(deleting).toBeHidden()

  // 6. Cleanup removes the bytes and text; the pin keeps a minimal marker and the confirmed evidence stays.
  await expect.poll(async () => {
    const res = await page.request.get(`/api/v1/cv-versions/${cv.id}`)
    return ((await res.json()) as { lifecycle: string }).lifecycle
  }).toBe('deleted')
  await page.goto(`/applications/${applicationId}`)
  await expect(page.getByRole('dialog', { name: `Slice 3 role ${stamp}` }).getByLabel('CV you submitted')).toHaveValue(
    cv.id,
  )
  await page.goto('/evidence')
  await page.getByRole('button', { name: /^Confirmed \(/ }).click()
  await expect(page.getByRole('heading', { name: edited })).toBeVisible()
})
