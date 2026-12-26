import { fireEvent, screen, within } from '@testing-library/react'
import { Route, Routes } from 'react-router-dom'
import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { FitPanel } from './FitPanel'

type FitView = components['schemas']['FitView']
type Job = components['schemas']['Job']

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const REQ_MUST = '11111111-1111-4111-8111-111111111111'
const REQ_NICE = '33333333-3333-4333-8333-333333333333'
const EV_A = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'

const job = {
  id: JOB_ID,
  requirements: [
    { id: REQ_MUST, text: 'SQL', priority: 'must_have', origin: 'manual' },
    { id: REQ_NICE, text: 'Excel', priority: 'nice_to_have', origin: 'manual' },
  ],
} as unknown as Job

const inputRevision = { jobRequirementsRevision: 3, confirmedEvidenceRevision: 7 }
const base = { refreshing: false, inputRevision, refreshSequence: 2, computedAt: '2026-12-19T10:00:00Z' } as const

const evidence = [
  { id: EV_A, kind: 'project', title: 'Built SQL reports', description: '', status: 'confirmed' },
]

function mount(api: ReturnType<typeof installMockApi>, fit: FitView, jobOverride: Job = job) {
  api.on('GET', '/evidence', () => ({ body: evidence }))
  api.on('GET', '/workspace', () => ({
    body: { storage: 'local', model: { available: true, provider: 'Anthropic', model: 'claude-sonnet-5-5' }, disclosureVersion: 1 },
  }))
  renderAt(<FitPanel job={jobOverride} fit={fit} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
}

describe('FitPanel states', () => {
  it('shows not-run with its disclosed action and no rows', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'not_run', mappings: [] })

    expect(await screen.findByRole('heading', { name: 'Evidence fit' })).toBeInTheDocument()
    expect(screen.getByText('Not run yet')).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: 'Check evidence fit with Anthropic' })).toBeInTheDocument()
    expect(screen.queryByText('SQL')).toBeNull()
  })

  it('lists current rows grouped by priority, with citations and no score or percentage', async () => {
    const api = installMockApi()
    mount(api, {
      ...base,
      state: 'current',
      mappings: [
        { requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A], note: 'Used SQL daily.' },
        { requirementId: REQ_NICE, support: 'none', evidenceIds: [] },
      ],
    })

    const sql = (await screen.findByText('SQL')).closest('li') as HTMLElement
    expect(within(sql).getByText('Direct')).toBeInTheDocument()
    expect(await within(sql).findByRole('link', { name: 'Built SQL reports' })).toHaveAttribute('href', `/evidence/${EV_A}`)
    expect(within(sql).getByText('Used SQL daily.')).toBeInTheDocument()
    const excel = screen.getByText('Excel').closest('li') as HTMLElement
    expect(within(excel).getByText('None')).toBeInTheDocument()
    expect(document.body.textContent).not.toMatch(/%|\bscore\b|\bband\b/i)
  })

  it('does not present mappings from an older job requirements revision as current support', async () => {
    const api = installMockApi()
    mount(
      api,
      {
        ...base,
        state: 'current',
        mappings: [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A], note: 'Used SQL daily.' }],
      },
      { ...job, requirementsRevision: 4 } as Job,
    )

    expect(await screen.findByRole('heading', { name: 'Evidence fit' })).toBeInTheDocument()
    expect(screen.getByText('Refreshing evidence fit…')).toBeInTheDocument()
    expect(screen.queryByText('Current')).toBeNull()
    expect(screen.queryByText('SQL')).toBeNull()
  })

  it('shows stale as a banner with no current rows', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'stale', reasonCode: 'FIT_EVIDENCE_CHANGED', mappings: [] })

    expect(await screen.findByText('Stale: these results are not current')).toBeInTheDocument()
    expect(screen.queryByText('SQL')).toBeNull()
  })

  it('dims the settled rows while a refresh runs, and offers the dated previous result separately', async () => {
    const api = installMockApi()
    mount(api, {
      ...base,
      refreshing: true,
      state: 'current',
      mappings: [],
      previous: {
        computedAt: '2026-12-19T10:00:00Z',
        inputRevision,
        refreshSequence: 2,
        mappings: [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A] }],
      },
    } as FitView)

    expect(await screen.findByText('Refreshing evidence fit…')).toBeInTheDocument()
    const previous = screen.getByRole('region', { name: /Previous result/ })
    expect(within(previous).getByText('SQL')).toBeInTheDocument()
    expect(within(previous).getByText('Must-have')).toBeInTheDocument()
    expect(screen.queryByText('Current')).toBeNull()
  })

  it('shows unable to assess with its coded reason, not a none row', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'unable_to_assess', reasonCode: 'FIT_PROVIDER_FAILED', mappings: [] })

    expect(await screen.findByText('Nothing could be assessed')).toBeInTheDocument()
    expect(screen.getByText("The provider didn't respond. Nothing was changed.")).toBeInTheDocument()
  })
})

describe('FitPanel citation navigation', () => {
  it('opens the cited Evidence Item when its chip is activated', async () => {
    const api = installMockApi()
    api.on('GET', '/evidence', () => ({ body: evidence }))
    api.on('GET', '/workspace', () => ({
      body: { storage: 'local', model: { available: false }, disclosureVersion: 1 },
    }))
    const fit: FitView = {
      ...base,
      state: 'current',
      mappings: [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A] }],
    }
    renderAt(
      <Routes>
        <Route path={`/evidence/${EV_A}`} element={<p>Evidence detail opened</p>} />
        <Route path="*" element={<FitPanel job={job} fit={fit} />} />
      </Routes>,
      { path: `/jobs/${JOB_ID}`, routePattern: '/*' },
    )

    fireEvent.click(await screen.findByRole('link', { name: 'Built SQL reports' }))
    expect(await screen.findByText('Evidence detail opened')).toBeInTheDocument()
  })
})

describe('FitPanel refresh control per state', () => {
  const current: FitView = {
    ...base,
    state: 'current',
    mappings: [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A] }],
  }

  it('offers a primary refresh inside the stale banner', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'stale', reasonCode: 'FIT_EVIDENCE_CHANGED', mappings: [] })
    const banner = (await screen.findByRole('note')) as HTMLElement
    const button = await within(banner).findByRole('button', { name: 'Refresh evidence fit with Anthropic' })
    expect(button).toHaveClass('btn-primary')
  })

  it('offers a plain retry inside the unable banner', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'unable_to_assess', reasonCode: 'FIT_PROVIDER_FAILED', mappings: [] })
    const banner = (await screen.findByText('Nothing could be assessed')).closest('.banner') as HTMLElement
    const button = await within(banner).findByRole('button', { name: 'Retry evidence fit with Anthropic' })
    expect(button).not.toHaveClass('btn-primary')
  })

  it('offers a small refresh when the result is current', async () => {
    const api = installMockApi()
    mount(api, current)
    const button = await screen.findByRole('button', { name: 'Refresh evidence fit with Anthropic' })
    expect(button).toHaveClass('btn-sm')
  })

  it('offers no refresh while inputs are missing or a refresh is running', async () => {
    const api = installMockApi()
    mount(api, { ...base, state: 'unable_to_assess', reasonCode: 'FIT_REQUIREMENTS_MISSING', mappings: [] })
    await screen.findByText('Nothing to compare yet')
    expect(screen.queryByRole('button', { name: /evidence fit with Anthropic/ })).toBeNull()
  })

  it('offers no refresh while a refresh is running', async () => {
    const api = installMockApi()
    mount(api, { ...current, refreshing: true })
    await screen.findByText('Refreshing evidence fit…')
    expect(screen.queryByRole('button', { name: /evidence fit with Anthropic/ })).toBeNull()
  })
})
