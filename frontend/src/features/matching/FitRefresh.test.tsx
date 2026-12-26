import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { FitRefresh } from './FitRefresh'

const JOB_ID = '22222222-2222-4222-8222-222222222222'

function workspace(active: { provider: string; model: string } | null) {
  return {
    storage: 'local',
    model: active ? { available: true, provider: active.provider, model: active.model } : { available: false },
    disclosureVersion: 1,
  }
}

function mount(api: ReturnType<typeof installMockApi>, active: { provider: string; model: string } | null) {
  api.on('GET', '/workspace', () => ({ body: workspace(active) }))
  renderAt(<FitRefresh jobId={JOB_ID} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
}

const ANTHROPIC = { provider: 'Anthropic', model: 'claude-sonnet-5-5' }

describe('FitRefresh', () => {
  it('names the destination and both data categories, and sends nothing when opened', async () => {
    const api = installMockApi()
    mount(api, ANTHROPIC)

    const button = await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText(/job's requirements/)).toBeInTheDocument()
    expect(within(dialog).getByText(/confirmed evidence/)).toBeInTheDocument()
    expect(within(dialog).getByText(/Anthropic, model claude-sonnet-5-5/)).toBeInTheDocument()
    expect(api.requests.filter((r) => r.method !== 'GET')).toEqual([])
  })

  it('issues one map_requirements grant for both categories, then posts the same action once', async () => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'grant-token' } }))
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => ({
      body: {
        disposition: 'completed',
        replayed: false,
        fit: {
          state: 'current',
          refreshing: false,
          inputRevision: { jobRequirementsRevision: 1, confirmedEvidenceRevision: 1 },
          refreshSequence: 1,
          mappings: [],
        },
      },
    }))
    mount(api, ANTHROPIC)

    const button = await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)
    fireEvent.click(await screen.findByRole('button', { name: 'Send to Anthropic' }))

    await waitFor(() =>
      expect(api.requests.filter((r) => r.path === `/jobs/${JOB_ID}/match/evidence-fit`)).toHaveLength(1),
    )
    const grant = api.requests.find((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(grant?.body).toMatchObject({
      purpose: 'map_requirements',
      resourceId: JOB_ID,
      intent: {
        provider: 'Anthropic',
        model: 'claude-sonnet-5-5',
        categories: ['job_requirements', 'confirmed_evidence'],
      },
    })
    const post = api.requests.find((r) => r.path === `/jobs/${JOB_ID}/match/evidence-fit`)
    expect(post?.body).toEqual({ actionId: (grant?.body as { actionId: string }).actionId, confirmationToken: 'grant-token' })
  })

  it('is disabled with the off reason when no model is connected', async () => {
    const api = installMockApi()
    mount(api, null)

    const button = await screen.findByRole('button', { name: 'Check evidence fit' })
    await waitFor(() => expect(button).toBeDisabled())
    expect(screen.getByText('Off: no model is connected. Everything else still works.')).toBeInTheDocument()
  })
})

describe('FitRefresh retry rules', () => {
  const COMPLETED = {
    disposition: 'completed',
    replayed: false,
    fit: {
      state: 'current',
      refreshing: false,
      inputRevision: { jobRequirementsRevision: 1, confirmedEvidenceRevision: 1 },
      refreshSequence: 1,
      mappings: [],
    },
  }

  async function sendFromButton() {
    const button = await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)
    fireEvent.click(await screen.findByRole('button', { name: 'Send to Anthropic' }))
  }

  function grants(api: ReturnType<typeof installMockApi>) {
    return api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')
  }
  function posts(api: ReturnType<typeof installMockApi>) {
    return api.requests.filter((r) => r.method === 'POST' && r.path === `/jobs/${JOB_ID}/match/evidence-fit`)
  }

  it('retries an unavailable error with the same action and grant, so the server can replay it', async () => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'grant-token' } }))
    let calls = 0
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => {
      calls += 1
      return calls === 1 ? { status: 503, body: { code: 'MODEL_UNAVAILABLE' } } : { body: COMPLETED }
    })
    mount(api, ANTHROPIC)

    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(1))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check evidence fit with Anthropic' })).toBeEnabled())
    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(2))

    expect(grants(api)).toHaveLength(1)
    expect(posts(api)[1].body).toEqual(posts(api)[0].body)
  })

  it.each([
    [
      'a completed result with every row unusable',
      { ...COMPLETED, fit: { ...COMPLETED.fit, state: 'unable_to_assess', reasonCode: 'FIT_PROVIDER_FAILED' } },
    ],
    ['a replayed terminal result', { ...COMPLETED, replayed: true }],
  ])('starts a fresh action and grant after %s', async (_label, terminalBody) => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    let grant = 0
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: `grant-${++grant}` } }))
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => ({ body: terminalBody }))
    mount(api, ANTHROPIC)

    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(1))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check evidence fit with Anthropic' })).toBeEnabled())
    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(2))

    expect(grants(api)).toHaveLength(2)
    expect(posts(api)[1].body).not.toEqual(posts(api)[0].body)
  })

  it('starts a fresh action after a recorded failed result', async () => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    let grant = 0
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: `grant-${++grant}` } }))
    let calls = 0
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => {
      calls += 1
      return { body: calls === 1 ? { ...COMPLETED, disposition: 'failed' } : COMPLETED }
    })
    mount(api, ANTHROPIC)

    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(1))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Check evidence fit with Anthropic' })).toBeEnabled())
    await sendFromButton()
    await waitFor(() => expect(posts(api)).toHaveLength(2))

    expect(grants(api)).toHaveLength(2)
    expect(posts(api)[1].body).not.toEqual(posts(api)[0].body)
  })
})

describe('FitRefresh conflicts', () => {
  async function sendFromButton() {
    const button = await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)
    fireEvent.click(await screen.findByRole('button', { name: 'Send to Anthropic' }))
  }
  const grantsOf = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')
  const postsOf = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'POST' && r.path === `/jobs/${JOB_ID}/match/evidence-fit`)

  it('explains a changed-input conflict, does not re-send by itself, and starts a fresh action next time', async () => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    let grant = 0
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: `grant-${++grant}` } }))
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => ({ status: 409, body: { code: 'FIT_INPUTS_CHANGED' } }))
    mount(api, ANTHROPIC)

    await sendFromButton()
    expect(
      await screen.findByText(
        'The requirements or your confirmed evidence changed while this check ran. Nothing was applied. Check again to see the current result.',
      ),
    ).toBeInTheDocument()
    expect(postsOf(api)).toHaveLength(1)

    await sendFromButton()
    await waitFor(() => expect(postsOf(api)).toHaveLength(2))
    expect(grantsOf(api)).toHaveLength(2)
  })

  it('explains a superseded result', async () => {
    const api = installMockApi()
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-token' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'grant-token' } }))
    api.on('POST', `/jobs/${JOB_ID}/match/evidence-fit`, () => ({ status: 409, body: { code: 'FIT_SUPERSEDED' } }))
    mount(api, ANTHROPIC)

    await sendFromButton()
    expect(await screen.findByText('A newer check replaced this one. Its result is shown when it finishes.')).toBeInTheDocument()
  })
})

describe('FitRefresh focus', () => {
  // A real modal dialog moves focus inside itself when it opens. The jsdom polyfill does not, so the test does it.
  it('returns focus to the refresh button after Cancel and after Escape', async () => {
    const api = installMockApi()
    mount(api, ANTHROPIC)

    const trigger = await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })
    await waitFor(() => expect(trigger).toBeEnabled())

    trigger.focus()
    fireEvent.click(trigger)
    const cancel = await screen.findByRole('button', { name: 'Cancel' })
    cancel.focus()
    fireEvent.click(cancel)
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(document.activeElement).toBe(trigger)

    trigger.focus()
    fireEvent.click(trigger)
    const dialog = await screen.findByRole('dialog')
    screen.getByRole('button', { name: 'Cancel' }).focus()
    fireEvent(dialog, new Event('cancel', { cancelable: true }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(document.activeElement).toBe(trigger)
  })
})
