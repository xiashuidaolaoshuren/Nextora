import { expect, test, type Page, type Request } from '@playwright/test'

// Requires the real backend (no model key). The Evidence library runs against it unchanged. The suggestion action
// needs a model, so only the workspace model status, the grant and the suggestion call are answered here; nothing
// reaches a provider.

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
    ['nextora.disclosure.dismissedVersion', String(disclosureVersion)],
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

async function uploadCv(page: Page): Promise<string> {
  const name = `t9f-${Date.now()}-${Math.floor(Math.random() * 1e6)}.pdf`
  const res = await page.request.post('/api/v1/cv-versions', {
    multipart: { file: { name, mimeType: 'application/pdf', buffer: syntheticCv() } },
  })
  expect(res.status()).toBe(201)
  const body = (await res.json()) as { extractionState: string }
  expect(body.extractionState).toBe('ready')
  return name
}

type Disposition = 'completed' | 'discarded' | 'failed' | 'interrupted'

// The workspace reports the active provider and model, so the page must work for whichever one it is.
const PROVIDERS = [
  { provider: 'Anthropic', model: 'test-model' },
  { provider: 'DeepSeek', model: 'deepseek-v4-pro' },
]
const suggestLabel = (provider: string) => `Suggest evidence with ${provider}`

// Answers only the three model-dependent calls and records what the browser sent.
async function fakeModel(page: Page, disposition: Disposition, active = PROVIDERS[0]) {
  const sent: { grants: unknown[]; suggestions: unknown[] } = { grants: [], suggestions: [] }
  await page.route('**/api/v1/workspace', (route) =>
    route.fulfill({
      json: { storage: 'local', model: { available: true, ...active }, disclosureVersion: 1 },
    }),
  )
  await page.route('**/api/v1/confirmations', (route, request: Request) => {
    sent.grants.push(request.postDataJSON())
    return route.fulfill({ json: { confirmationToken: 'e2e-token' } })
  })
  await page.route('**/api/v1/cv-versions/*/evidence-suggestions', (route, request: Request) => {
    sent.suggestions.push(request.postDataJSON())
    return route.fulfill({ json: { callId: null, disposition, replayed: false } })
  })
  return sent
}

test('manual evidence is added, edited and withdrawn with no model', async ({ page }) => {
  const title = `Warehouse lead ${Date.now()}`
  await skipDisclosure(page)
  await page.goto('/evidence')

  // A fresh workspace shows Add evidence in the page head and in the empty state.
  await page.getByRole('button', { name: 'Add evidence' }).first().click()
  const dialog = page.getByRole('dialog', { name: 'Add evidence by hand' })
  await dialog.getByLabel('Title').fill(title)
  await dialog.getByLabel('Description').fill('Led a team of four on night shifts.')
  await dialog.getByLabel('Start date').fill('2024-03')
  await dialog.getByRole('button', { name: 'Save evidence' }).click()
  await expect(dialog).toBeHidden()

  await page.getByRole('button', { name: /^Confirmed \(/ }).click()
  // Edit mode replaces the heading with a form, so the card is held by its element id from here on.
  const found = page.locator('article', { has: page.getByRole('heading', { name: title }) })
  await expect(found).toContainText('Used in matching')
  const card = page.locator(`[id="${await found.getAttribute('id')}"]`)

  await card.getByRole('button', { name: 'Edit' }).click()
  await card.getByLabel('Organization').fill('Tsing Yi Logistics')
  await card.getByRole('button', { name: 'Save changes' }).click()
  await expect(card.getByRole('button', { name: 'Withdraw' })).toBeVisible()

  await card.getByRole('button', { name: 'Withdraw' }).click()
  const ask = page.getByRole('dialog', { name: 'Withdraw this evidence?' })
  await ask.getByRole('button', { name: 'Withdraw' }).click()
  await expect(card).toBeHidden()
  await page.getByRole('button', { name: /^Rejected \(/ }).click()
  const rejected = page.locator('article', { has: page.getByRole('heading', { name: title }) })
  await expect(rejected).toContainText('Not used')
  await expect(rejected.getByRole('button')).toHaveCount(0)
})

test('a missing or foreign Evidence ID shows not-found', async ({ page }) => {
  await skipDisclosure(page)
  await page.goto('/evidence/11111111-1111-4111-8111-111111111111')
  await expect(page.getByRole('alert')).toContainText('That record could not be found.')
})

test('without a model the suggestion action is off and says why', async ({ page }) => {
  const name = await uploadCv(page)
  await skipDisclosure(page)
  await page.goto('/cvs')
  const row = page.locator('article', { hasText: name })
  // No provider is configured, so the disabled action names none.
  await expect(row.getByRole('button', { name: 'Suggest evidence', exact: true })).toBeDisabled()
  await expect(row).toContainText('Suggesting evidence needs a model, which is not available right now.')
})

for (const active of PROVIDERS) {
  test(`suggesting from a CV discloses what is sent to ${active.provider} and sends it only on Send`, async ({
    page,
  }) => {
    const name = await uploadCv(page)
    const sent = await fakeModel(page, 'completed', active)
    await skipDisclosure(page)
    await page.goto('/cvs')
    const row = page.locator('article', { hasText: name })

    await row.getByRole('button', { name: suggestLabel(active.provider) }).click()
    const dialog = page.getByRole('dialog', { name: 'Suggest evidence from this CV' })
    await expect(dialog).toContainText(
      `the extracted text of this CV to ${active.provider}, model ${active.model}`,
    )
    await dialog.getByRole('button', { name: 'Cancel' }).click()
    await expect(dialog).toBeHidden()
    expect(sent).toEqual({ grants: [], suggestions: [] })

    await row.getByRole('button', { name: suggestLabel(active.provider) }).click()
    await dialog.getByRole('button', { name: 'Send and suggest' }).click()
    await expect(dialog.getByRole('status')).toHaveText('Suggestions are waiting under To review in Evidence.')

    expect(sent.grants).toHaveLength(1)
    expect(sent.grants[0]).toMatchObject({
      purpose: 'suggest_evidence',
      intent: { ...active, disclosureVersion: 1, categories: ['extracted_cv_text'] },
    })
    const actionId = (sent.grants[0] as { actionId: string }).actionId
    expect(sent.suggestions).toEqual([{ actionId, confirmationToken: 'e2e-token' }])
  })
}

test('a suggestion discarded by CV deletion says nothing was added', async ({ page }) => {
  const name = await uploadCv(page)
  await fakeModel(page, 'discarded')
  await skipDisclosure(page)
  await page.goto('/cvs')
  const row = page.locator('article', { hasText: name })

  await row.getByRole('button', { name: suggestLabel(PROVIDERS[0].provider) }).click()
  const dialog = page.getByRole('dialog', { name: 'Suggest evidence from this CV' })
  await dialog.getByRole('button', { name: 'Send and suggest' }).click()
  await expect(dialog.getByRole('status')).toHaveText(
    'Suggestions were discarded because the CV is being deleted. No Items were added.',
  )
})
