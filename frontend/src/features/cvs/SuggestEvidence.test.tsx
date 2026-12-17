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

// The workspace reports the active provider and model; nothing in the UI knows either name in advance.
const ANTHROPIC = { provider: 'Anthropic', model: 'claude-sonnet-5-5' }
const DEEPSEEK = { provider: 'DeepSeek', model: 'deepseek-v4-pro' }
const PROVIDERS = [ANTHROPIC, DEEPSEEK]

const suggestLabel = (provider: string) => `Suggest evidence with ${provider}`

function mount(api: ReturnType<typeof installMockApi>, active = ANTHROPIC) {
  api.on('GET', '/cv-versions', () => ({ body: [row] }))
  api.on('GET', '/workspace', () => ({
    body: {
      storage: 'local',
      model: { available: true, provider: active.provider, model: active.model },
      disclosureVersion: 1,
    },
  }))
  renderAt(<CVsPage />, { path: '/cvs' })
}

describe('the suggest button', () => {
  it.each(PROVIDERS)('names $provider when the workspace reports it', async (active) => {
    const api = installMockApi()
    mount(api, active)

    const suggest = await screen.findByRole('button', { name: suggestLabel(active.provider) })
    await waitFor(() => expect(suggest).toBeEnabled())
  })

  it('does not invent a provider when the workspace reports none', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [row] }))
    api.on('GET', '/workspace', () => ({
      body: { storage: 'local', model: { available: true }, disclosureVersion: 1 },
    }))
    renderAt(<CVsPage />, { path: '/cvs' })

    const suggest = await screen.findByRole('button', { name: 'Suggest evidence' })
    await waitFor(() => expect(suggest).toBeEnabled())
  })
})

describe.each(PROVIDERS)('confirming a suggestion from a CV under $provider', (active) => {
  it('issues one suggest_evidence grant naming it, and a retry sends the same action', async () => {
    const api = installMockApi()
    mount(api, active)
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

    const suggest = await screen.findByRole('button', { name: suggestLabel(active.provider) })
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
        provider: active.provider,
        model: active.model,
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

describe('the grant states the disclosure the workspace reported', () => {
  it('echoes the disclosed provider, model and disclosure version', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [row] }))
    api.on('GET', '/workspace', () => ({
      body: {
        storage: 'local',
        model: { available: true, provider: 'Example AI', model: 'example-model-1' },
        disclosureVersion: 2,
      },
    }))
    renderAt(<CVsPage />, { path: '/cvs' })
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    api.on('POST', '/cv-versions/cv-1/evidence-suggestions', () => ({
      body: { callId: null, disposition: 'completed', replayed: false },
    }))

    const suggest = await screen.findByRole('button', { name: suggestLabel('Example AI') })
    await waitFor(() => expect(suggest).toBeEnabled())
    fireEvent.click(suggest)
    const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send and suggest' }))
    await within(dialog).findByText('Suggestions are waiting under To review in Evidence.')

    const grant = api.requests.find((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(grant?.body).toMatchObject({
      purpose: 'suggest_evidence',
      intent: { provider: 'Example AI', model: 'example-model-1', disclosureVersion: 2 },
    })
  })
})

describe('retrying after a recorded terminal failure', () => {
  const messages = {
    failed: 'Suggesting evidence failed. Try again.',
    interrupted: 'The suggestion was interrupted. Try again.',
  } as const

  it.each(['failed', 'interrupted'] as const)(
    'a Send after a %s result issues a fresh grant and a fresh action',
    async (disposition) => {
      const api = installMockApi()
      mount(api)
      let grants = 0
      api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
      api.on('POST', '/confirmations', () => {
        grants += 1
        return { body: { confirmationToken: `token-${grants}` } }
      })
      let attempts = 0
      api.on('POST', '/cv-versions/cv-1/evidence-suggestions', () => {
        attempts += 1
        const result = attempts === 1 ? disposition : 'completed'
        return { body: { callId: null, disposition: result, replayed: false } }
      })
      api.on('GET', '/evidence', () => ({ body: [] }))

      const suggest = await screen.findByRole('button', { name: suggestLabel(ANTHROPIC.provider) })
      await waitFor(() => expect(suggest).toBeEnabled())
      fireEvent.click(suggest)
      const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
      const send = () => within(dialog).getByRole('button', { name: 'Send and suggest' })

      fireEvent.click(send())
      expect(await within(dialog).findByText(messages[disposition])).toBeInTheDocument()
      fireEvent.click(send())
      await waitFor(() => expect(attempts).toBe(2))

      expect(grants).toBe(2)
      const posts = api.requests
        .filter((r) => r.path.includes('evidence-suggestions'))
        .map((r) => r.body as { actionId: string; confirmationToken: string })
      expect(posts[1].actionId).not.toBe(posts[0].actionId)
      expect(posts[1].confirmationToken).toBe('token-2')
    },
  )
})

describe('suggestion results', () => {
  async function sendWith(api: ReturnType<typeof installMockApi>, reply: () => { status?: number; body?: unknown }) {
    mount(api)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    api.on('POST', '/cv-versions/cv-1/evidence-suggestions', reply)
    api.on('GET', '/evidence', () => ({ body: [] }))
    const suggest = await screen.findByRole('button', { name: suggestLabel(ANTHROPIC.provider) })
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
    expect(screen.queryByRole('button', { name: /^Suggest evidence/ })).not.toBeInTheDocument()
  })
})

describe.each(PROVIDERS)('suggesting evidence from a CV under $provider', (active) => {
  it('opens a disclosure naming the provider, model and extracted CV text; cancel sends nothing', async () => {
    const api = installMockApi()
    mount(api, active)

    const suggest = await screen.findByRole('button', { name: suggestLabel(active.provider) })
    await waitFor(() => expect(suggest).toBeEnabled())
    fireEvent.click(suggest)
    const dialog = await screen.findByRole('dialog', { name: 'Suggest evidence from this CV' })
    expect(dialog).toHaveTextContent(
      `the extracted text of this CV to ${active.provider}, model ${active.model}.`,
    )
    // The other provider is never named in a disclosure for this one.
    const other = PROVIDERS.find((candidate) => candidate !== active)
    expect(dialog).not.toHaveTextContent(other!.provider)
    expect(dialog).not.toHaveTextContent(other!.model)

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))

    expect(api.requests.some((r) => r.path.startsWith('/confirmations'))).toBe(false)
    expect(api.requests.some((r) => r.path.includes('evidence-suggestions'))).toBe(false)
  })
})
