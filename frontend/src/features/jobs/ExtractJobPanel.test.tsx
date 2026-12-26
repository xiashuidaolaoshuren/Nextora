import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { useMatch } from '../matching/useMatch'
import { ExtractJobPanel } from './ExtractJobPanel'
import { useJob } from './useJob'
import { useJobs } from './useJobs'

// Stands in for the Job page: active Job, match and list queries are what extraction refreshes.
function JobProbe() {
  useJob(JOB_ID)
  useMatch(JOB_ID)
  useJobs()
  return null
}

const MATCH_VIEW = {
  jobId: '22222222-2222-4222-8222-222222222222',
  rulesVersion: 'v3',
  assessedAt: '2026-12-23T08:00:00Z',
  assessmentDate: '2026-12-23',
  fit: {
    state: 'not_run',
    refreshing: false,
    inputRevision: { jobRequirementsRevision: 1, confirmedEvidenceRevision: 0 },
    refreshSequence: 0,
    mappings: [],
  },
  eligibility: [],
  preferences: [],
}

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const ANTHROPIC = { provider: 'Anthropic', model: 'claude-sonnet-5-5' }
const DEEPSEEK = { provider: 'DeepSeek', model: 'deepseek-v4-pro' }

function workspace(active: { provider: string; model: string } | null) {
  return {
    storage: 'local',
    model: active ? { available: true, provider: active.provider, model: active.model } : { available: false },
    disclosureVersion: 1,
  }
}

function mount(
  api: ReturnType<typeof installMockApi>,
  active: { provider: string; model: string } | null,
  withJobQuery = false,
) {
  api.on('GET', '/workspace', () => ({ body: workspace(active) }))
  renderAt(
    <>
      {withJobQuery ? <JobProbe /> : null}
      <ExtractJobPanel jobId={JOB_ID} />
    </>,
    { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' },
  )
}

describe('ExtractJobPanel availability', () => {
  it('sends nothing when it mounts', async () => {
    const api = installMockApi()
    mount(api, ANTHROPIC)

    await screen.findByRole('button', { name: `Extract fields with ${ANTHROPIC.provider}` })
    expect(api.requests.filter((r) => r.method !== 'GET')).toEqual([])
  })

  it.each([ANTHROPIC, DEEPSEEK])('names $provider and is enabled when the workspace reports it', async (active) => {
    const api = installMockApi()
    mount(api, active)

    const button = await screen.findByRole('button', { name: `Extract fields with ${active.provider}` })
    await waitFor(() => expect(button).toBeEnabled())
  })

  it('is disabled with the off reason when no model is connected', async () => {
    const api = installMockApi()
    mount(api, null)

    const button = await screen.findByRole('button', { name: 'Extract fields' })
    await waitFor(() => expect(button).toBeDisabled())
    expect(screen.getByText('Off: no model is connected. Everything else still works.')).toBeInTheDocument()
  })

  it('shows the destination and the data category before anything is sent', async () => {
    const api = installMockApi()
    mount(api, ANTHROPIC)

    await screen.findByRole('button', { name: `Extract fields with ${ANTHROPIC.provider}` })
    const note = screen.getByText(/job text/i)
    expect(note.textContent).toContain('Anthropic')
    expect(note.textContent).toContain('claude-sonnet-5-5')
    expect(api.requests.filter((r) => r.method === 'POST')).toEqual([])
  })
})

describe.each([ANTHROPIC, DEEPSEEK])('confirming an extraction under $provider', (active) => {
  it('issues one extract_job grant naming the disclosed provider, then posts the same action', async () => {
    const api = installMockApi()
    mount(api, active)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    api.on('POST', `/jobs/${JOB_ID}/extraction`, () => ({
      body: { callId: null, disposition: 'completed', replayed: false },
    }))

    const button = await screen.findByRole('button', { name: `Extract fields with ${active.provider}` })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)
    const dialog = await screen.findByRole('dialog', { name: 'Extract fields from this job' })
    fireEvent.click(within(dialog).getByRole('button', { name: `Send to ${active.provider}` }))
    await waitFor(() =>
      expect(api.requests.some((r) => r.path === `/jobs/${JOB_ID}/extraction`)).toBe(true),
    )

    const grants = api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(grants).toHaveLength(1)
    expect(grants[0].body).toEqual({
      purpose: 'extract_job',
      resourceId: JOB_ID,
      actionId: expect.any(String),
      intent: {
        provider: active.provider,
        model: active.model,
        disclosureVersion: 1,
        categories: ['sanitized_job_text'],
      },
    })
    const actionId = (grants[0].body as { actionId: string }).actionId
    const posts = api.requests.filter((r) => r.path === `/jobs/${JOB_ID}/extraction`).map((r) => r.body)
    expect(posts).toEqual([{ actionId, confirmationToken: 'token-1' }])
  })
})

describe('extraction results', () => {
  function mountWithSend(
    api: ReturnType<typeof installMockApi>,
    reply: () => { body: unknown } | Promise<{ body: unknown }>,
  ) {
    mount(api, DEEPSEEK, true)
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: MATCH_VIEW }))
    api.on('GET', '/jobs', () => ({ body: [] }))
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: { id: JOB_ID, status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z', fieldOrigins: {}, requirements: [], requirementsRevision: 1, languageRequirements: [] } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    let token = 0
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: `token-${++token}` } }))
    api.on('POST', `/jobs/${JOB_ID}/extraction`, reply)
  }

  async function sendFromDialog() {
    const button = await screen.findByRole('button', { name: `Extract fields with ${DEEPSEEK.provider}` })
    await waitFor(() => expect(button).toBeEnabled())
    fireEvent.click(button)
    const dialog = await screen.findByRole('dialog', { name: 'Extract fields from this job' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send to DeepSeek' }))
    return dialog
  }

  it('closes the dialog on Send and shows a pending banner while the Job stays editable', async () => {
    const api = installMockApi()
    let release: () => void = () => {}
    const gate = new Promise<void>((resolve) => { release = resolve })
    mountWithSend(api, async () => {
      await gate
      return { body: { callId: null, disposition: 'completed', replayed: false } }
    })

    const dialog = await sendFromDialog()
    await waitFor(() => expect(dialog).not.toBeInTheDocument())
    expect(screen.getByText('Extracting fields…')).toBeInTheDocument()
    release()
  })

  it('says completed, and re-reads the Job instead of writing the result into it', async () => {
    const api = installMockApi()
    mountWithSend(api, () => ({ body: { callId: null, disposition: 'completed', replayed: false } }))

    await sendFromDialog()
    expect(await screen.findByRole('status')).toHaveTextContent('Fields were extracted. Check each one below.')
    await waitFor(() =>
      expect(api.requests.filter((r) => r.method === 'GET' && r.path === `/jobs/${JOB_ID}`).length).toBeGreaterThan(0),
    )
    await waitFor(() => {
      const reads = (path: string) => api.requests.filter((r) => r.method === 'GET' && r.path === path).length
      expect(reads(`/jobs/${JOB_ID}`)).toBeGreaterThan(1)
      expect(reads(`/jobs/${JOB_ID}/match`)).toBeGreaterThan(1)
      expect(reads('/jobs')).toBeGreaterThan(1)
    })
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === `/jobs/${JOB_ID}/extraction`)).toHaveLength(1)
  })

  it.each([false, true])(
    'a deliberate second Send after a terminal result (replayed=%s) starts a fresh action and grant',
    async (replayed) => {
      const api = installMockApi()
      mountWithSend(api, () => ({ body: { callId: null, disposition: 'completed', replayed } }))

      await sendFromDialog()
      expect(await screen.findByRole('status')).toHaveTextContent(
        replayed ? 'This extraction was already applied to the job.' : 'Fields were extracted. Check each one below.',
      )
      await waitFor(() => expect(api.requests.filter((r) => r.method === 'GET' && r.path === `/jobs/${JOB_ID}`).length).toBeGreaterThan(1))

      await sendFromDialog()
      await waitFor(() => expect(api.requests.filter((r) => r.path === `/jobs/${JOB_ID}/extraction`)).toHaveLength(2))
      const grants = api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')
      const posts = api.requests.filter((r) => r.path === `/jobs/${JOB_ID}/extraction`).map((r) => r.body)
      expect(grants).toHaveLength(2)
      expect((grants[0].body as { actionId: string }).actionId).not.toBe((grants[1].body as { actionId: string }).actionId)
      expect(posts[1]).toEqual({
        actionId: (grants[1].body as { actionId: string }).actionId,
        confirmationToken: 'token-2',
      })
    },
  )

  it('says it did not finish, can be dismissed, and a retry starts a new action', async () => {
    const api = installMockApi()
    mountWithSend(api, () => ({ body: { callId: null, disposition: 'failed', replayed: false } }))

    await sendFromDialog()
    expect(await screen.findByText("Extraction didn't finish")).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    const dialog = await screen.findByRole('dialog', { name: 'Extract fields from this job' })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Send to DeepSeek' }))
    await waitFor(() => expect(api.requests.filter((r) => r.path === '/confirmations')).toHaveLength(2))
  })

  it('says nothing was applied when the result was discarded', async () => {
    const api = installMockApi()
    mountWithSend(api, () => ({ body: { callId: null, disposition: 'discarded', replayed: false } }))

    await sendFromDialog()
    expect(await screen.findByRole('status')).toHaveTextContent(
      'The job changed before extraction finished, so nothing was applied.',
    )
  })
})
