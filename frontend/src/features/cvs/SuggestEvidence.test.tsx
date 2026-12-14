import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { CVsPage } from './CVsPage'

const row = {
  id: 'cv-1',
  lifecycle: 'active',
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  label: 'Backend 2026',
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

function mount(api: ReturnType<typeof installMockApi>) {
  api.on('GET', '/cv-versions', () => ({ body: [row] }))
  api.on('GET', '/workspace', () => ({
    body: {
      storage: 'local',
      model: { available: true, provider: 'Anthropic', model: 'claude-sonnet-5-5' },
      disclosureVersion: 1,
    },
  }))
  renderAt(<CVsPage />, { path: '/cvs' })
}

describe('confirming a suggestion from a CV', () => {
  it('issues one suggest_evidence grant, and a retry sends the same action', async () => {
    const api = installMockApi()
    mount(api)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    let attempts = 0
    api.on('POST', '/cv-versions/cv-1/evidence-suggestions', () => {
      attempts += 1
      if (attempts === 1) {
        return { status: 503, body: { type: 'about:blank', title: 'Unavailable', status: 503, code: 'MODEL_UNAVAILABLE' } }
      }
      return { body: { callId: null, disposition: 'completed', replayed: false } }
    })

    const suggest = await screen.findByRole('button', { name: 'Suggest evidence with Claude' })
    await waitFor(() => expect(suggest).toBeEnabled())
    fireEvent.click(suggest)
    const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
    const send = () => within(dialog).getByRole('button', { name: 'Send and suggest' })

    fireEvent.click(send())
    await waitFor(() => expect(attempts).toBe(1))
    await waitFor(() => expect(send()).toBeEnabled())
    fireEvent.click(send())
    await waitFor(() => expect(attempts).toBe(2))

    const grants = api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(grants).toHaveLength(1)
    expect(grants[0].body).toEqual({
      purpose: 'suggest_evidence',
      resourceId: 'cv-1',
      actionId: expect.any(String),
      intent: {
        provider: 'Anthropic',
        model: 'claude-sonnet-5-5',
        disclosureVersion: 1,
        categories: ['extracted_cv_text'],
      },
    })
    const actionId = (grants[0].body as { actionId: string }).actionId
    const posts = api.requests.filter((r) => r.path.includes('evidence-suggestions')).map((r) => r.body)
    expect(posts).toEqual([
      { actionId, confirmationToken: 'token-1' },
      { actionId, confirmationToken: 'token-1' },
    ])
  })
})

describe('suggestion results', () => {
  async function sendWith(api: ReturnType<typeof installMockApi>, reply: () => { status?: number; body?: unknown }) {
    mount(api)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    api.on('POST', '/cv-versions/cv-1/evidence-suggestions', reply)
    api.on('GET', '/evidence', () => ({ body: [] }))
    const suggest = await screen.findByRole('button', { name: 'Suggest evidence with Claude' })
    await waitFor(() => expect(suggest).toBeEnabled())
    fireEvent.click(suggest)
    const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send and suggest' }))
    return dialog
  }

  it('reports completed suggestions', async () => {
    const api = installMockApi()
    const dialog = await sendWith(api, () => ({ body: { callId: null, disposition: 'completed', replayed: false } }))

    expect(await within(dialog).findByText('Suggestions are waiting under To review in Evidence.')).toBeInTheDocument()
  })

  it('says discarded suggestions added nothing', async () => {
    const api = installMockApi()
    const dialog = await sendWith(api, () => ({ body: { callId: null, disposition: 'discarded', replayed: false } }))

    expect(
      await within(dialog).findByText('Suggestions were discarded because the CV is being deleted. No Items were added.'),
    ).toBeInTheDocument()
  })

  it('explains a CV with too little text instead of a generic failure', async () => {
    const api = installMockApi()
    const dialog = await sendWith(api, () => ({
      status: 409,
      body: { type: 'about:blank', title: 'Conflict', status: 409, code: 'CV_TEXT_UNAVAILABLE' },
    }))

    expect(
      await within(dialog).findByText('This CV has too little text to suggest from. Add evidence by hand instead.'),
    ).toBeInTheDocument()
  })
})

describe('CVs without usable text', () => {
  it('offers no suggestion for a low-text CV and points to manual evidence instead', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [{ ...row, extractionState: 'low_text' }] }))
    api.on('GET', '/workspace', () => ({
      body: { storage: 'local', model: { available: true, provider: 'Anthropic', model: 'claude-sonnet-5-5' }, disclosureVersion: 1 },
    }))
    renderAt(<CVsPage />, { path: '/cvs' })

    expect(await screen.findByText('Little or no text found. It may be a scanned PDF.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Suggest evidence with Claude' })).not.toBeInTheDocument()
  })
})

describe('suggesting evidence from a CV', () => {
  it('opens a disclosure naming the provider, model and extracted CV text; cancel sends nothing', async () => {
    const api = installMockApi()
    mount(api)

    const suggest = await screen.findByRole('button', { name: 'Suggest evidence with Claude' })
    await waitFor(() => expect(suggest).toBeEnabled())
    fireEvent.click(suggest)
    const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
    expect(dialog).toHaveTextContent('Anthropic')
    expect(dialog).toHaveTextContent('claude-sonnet-5-5')
    expect(dialog).toHaveTextContent('the extracted text of this CV')

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))

    expect(api.requests.some((r) => r.path.startsWith('/confirmations'))).toBe(false)
    expect(api.requests.some((r) => r.path.includes('evidence-suggestions'))).toBe(false)
  })
})
