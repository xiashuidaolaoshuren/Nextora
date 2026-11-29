import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobDetailPage } from './JobDetailPage'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const OTHER_JOB_ID = '33333333-3333-4333-8333-333333333333'

const job = {
  id: JOB_ID,
  title: 'Analyst',
  hiringCompany: 'Acme',
  deadline: '2026-12-01',
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
  fieldOrigins: {},
  requirementsRevision: 1,
  requirements: [],
  languageRequirements: [],
}

const attempt = (id: string, jobId: string, status: string) => ({
  id,
  jobId,
  job: { id: jobId, status: 'manual', createdAt: '2026-11-01T02:00:00Z', updatedAt: '2026-11-01T02:00:00Z' },
  status,
  statusRevision: 1,
  deadline: null,
  notes: null,
  appliedAt: null,
  submittedCvVersionId: null,
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
})

function renderJob() {
  return renderAt(<JobDetailPage />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
}

describe('JobDetailPage attempts', () => {
  it('lists only this Job’s attempts, each with its own status', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job }))
    api.on('GET', '/applications', () => ({
      body: [
        attempt('a1', JOB_ID, 'interviewing'),
        attempt('a2', JOB_ID, 'saved'),
        attempt('a3', OTHER_JOB_ID, 'offer'),
      ],
    }))

    renderJob()

    const heading = await screen.findByRole('heading', { name: 'Applications' })
    const section = heading.closest('section') as HTMLElement
    await waitFor(() => expect(within(section).getByText('Interviewing')).toBeInTheDocument())
    expect(within(section).getByText('Saved')).toBeInTheDocument()
    expect(within(section).queryByText('Offer')).toBeNull()
  })

  it('shows each attempt’s deadline as a formatted date, or No deadline when it has none', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job }))
    api.on('GET', '/applications', () => ({
      body: [{ ...attempt('a1', JOB_ID, 'saved'), deadline: '2020-01-01' }, attempt('a2', JOB_ID, 'applied')],
    }))

    renderJob()

    const heading = await screen.findByRole('heading', { name: 'Applications' })
    const section = heading.closest('section') as HTMLElement
    await waitFor(() => expect(within(section).getByText('1 Jan 2020')).toBeInTheDocument())
    expect(within(section).getByText('No deadline')).toBeInTheDocument()
  })

  it('says there are no attempts yet for a Job without any', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job }))
    api.on('GET', '/applications', () => ({ body: [attempt('a3', OTHER_JOB_ID, 'offer')] }))

    renderJob()

    expect(await screen.findByText('No applications for this job yet')).toBeInTheDocument()
  })

  it('starts an attempt with the Job and its deadline, and sends nothing else', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job }))
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('POST', '/applications', () => ({ status: 201, body: attempt('a9', JOB_ID, 'saved') }))

    renderJob()

    fireEvent.click(await screen.findByRole('button', { name: 'Start an application' }))

    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1))
    expect(api.requests.find((r) => r.method === 'POST')?.body).toEqual({ jobId: JOB_ID, deadline: '2026-12-01' })
    expect(api.requests.filter((r) => r.path.includes('/provider') || r.path.includes('/extraction'))).toHaveLength(0)
  })
})
