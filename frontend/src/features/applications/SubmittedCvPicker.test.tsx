import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { ApplicationsPage } from './ApplicationsPage'

const APP_ID = '22222222-2222-4222-8222-222222222222'
const JOB_ID = '11111111-1111-4111-8111-111111111111'
const CV_ACTIVE = '33333333-3333-4333-8333-333333333331'
const CV_ARCHIVED = '33333333-3333-4333-8333-333333333332'
const CV_DELETED = '33333333-3333-4333-8333-333333333333'

const job = {
  id: JOB_ID,
  title: 'Data analyst',
  hiringCompany: 'Acme',
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
}

const application = (submittedCvVersionId: string | null) => ({
  id: APP_ID,
  jobId: JOB_ID,
  job,
  status: 'interviewing',
  statusRevision: 2,
  deadline: null,
  notes: null,
  appliedAt: '2026-11-05T13:15:00Z',
  submittedCvVersionId,
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-15T03:02:00Z',
})

const cvBase = {
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  parentVersionId: null,
  extractionState: 'ready',
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
} as const

const cvs = [
  { ...cvBase, id: CV_ACTIVE, lifecycle: 'active', label: 'Backend', isDefault: true },
  { ...cvBase, id: CV_ARCHIVED, lifecycle: 'archived', label: 'Old', isDefault: false },
  { id: CV_DELETED, lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' },
]

function openSheet(api: ReturnType<typeof installMockApi>, pinned: string | null) {
  api.on('GET', '/applications', () => ({ body: [application(pinned)] }))
  api.on('GET', `/applications/${APP_ID}`, () => ({ body: application(pinned) }))
  api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: [] }))
  api.on('GET', '/cv-versions', () => ({ body: cvs }))
  renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
}

describe('submitted CV picker', () => {
  it('lists active and archived CVs, and keeps a deleted pin visible but disabled', async () => {
    const api = installMockApi()
    openSheet(api, CV_DELETED)

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    const picker = await within(sheet).findByLabelText('CV you submitted')
    const options = within(picker).getAllByRole('option')
    expect(options.map((o) => o.textContent)).toEqual([
      'Unknown: not recorded',
      'Backend (default)',
      'Old (archived)',
      'Deleted CV',
    ])
    expect(options[3]).toBeDisabled()
    expect(picker).toHaveValue(CV_DELETED)
  })

  it('pins the chosen CV with a tri-state PATCH and clears it to null', async () => {
    const api = installMockApi()
    openSheet(api, null)
    api.on('PATCH', `/applications/${APP_ID}`, () => ({ body: application(CV_ACTIVE) }))

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    const picker = await within(sheet).findByLabelText('CV you submitted')
    fireEvent.change(picker, { target: { value: CV_ACTIVE } })
    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'PATCH')).toBe(true)
    })
    expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ submittedCvVersionId: CV_ACTIVE })
  })

  it('shows a pending pinned CV by its marker and does not offer a pending CV for new selection', async () => {
    const pendingId = '33333333-3333-4333-8333-333333333334'
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application(pendingId)] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application(pendingId) }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: [] }))
    api.on('GET', '/cv-versions', () => ({
      body: [
        ...cvs.filter((cv) => cv.id === CV_ACTIVE),
        { id: '33333333-3333-4333-8333-333333333335', lifecycle: 'deletion_pending' },
        { id: pendingId, lifecycle: 'deletion_pending' },
      ],
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    const picker = await within(sheet).findByLabelText('CV you submitted')
    const options = within(picker).getAllByRole('option')
    expect(options.map((option) => option.textContent)).toEqual(['Unknown: not recorded', 'Backend (default)', 'Deleting…'])
    expect(options[2]).toBeDisabled()
    expect(picker).toHaveValue(pendingId)
  })

  it('never pins the default automatically', async () => {
    const api = installMockApi()
    openSheet(api, null)

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    const picker = await within(sheet).findByLabelText('CV you submitted')
    expect(picker).toHaveValue('')
    expect(api.requests.some((r) => r.method === 'PATCH')).toBe(false)
  })
})
