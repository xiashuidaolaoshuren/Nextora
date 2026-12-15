import { screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { ApplicationsPage } from '../applications/ApplicationsPage'
import { JobAttempts } from '../jobs/JobAttempts'
import type { Job } from '../jobs/jobVm'

const JOB_ID = '11111111-1111-4111-8111-111111111111'
const CV_ACTIVE = '33333333-3333-4333-8333-333333333331'
const CV_PENDING = '33333333-3333-4333-8333-333333333332'
const CV_DELETED = '33333333-3333-4333-8333-333333333333'

const job = {
  id: JOB_ID,
  title: 'Data analyst',
  hiringCompany: 'Acme',
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
}

const app = (id: string, submittedCvVersionId: string) => ({
  id,
  jobId: JOB_ID,
  job,
  status: 'applied',
  statusRevision: 1,
  deadline: null,
  notes: null,
  appliedAt: null,
  submittedCvVersionId,
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-15T03:02:00Z',
})

const cvBase = {
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
} as const

const cvs = [
  { ...cvBase, id: CV_ACTIVE, lifecycle: 'active', label: 'Backend 2026' },
  { id: CV_PENDING, lifecycle: 'deletion_pending' },
  { id: CV_DELETED, lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' },
]

describe('pinned CV labels on Applications and Job attempts', () => {
  it('shows the pinned CV name or its marker, never the raw ID, on the Applications list', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({
      body: [app('a-active', CV_ACTIVE), app('a-pending', CV_PENDING), app('a-deleted', CV_DELETED)],
    }))
    api.on('GET', '/cv-versions', () => ({ body: cvs }))

    renderAt(<ApplicationsPage />, { path: '/applications' })

    expect(await screen.findByText('Backend 2026')).toBeInTheDocument()
    expect(screen.getByText('Deleting…')).toBeInTheDocument()
    expect(screen.getByText('Deleted CV')).toBeInTheDocument()
    expect(screen.queryByText(CV_ACTIVE)).toBeNull()
  })

  it('shows the same pinned labels on the Job attempts', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({
      body: [app('a-active', CV_ACTIVE), app('a-deleted', CV_DELETED)],
    }))
    api.on('GET', '/cv-versions', () => ({ body: cvs }))
    api.on('POST', '/applications', () => ({ status: 201, body: app('a-new', CV_ACTIVE) }))

    renderAt(<JobAttempts job={job as Job} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })

    await waitFor(() => expect(screen.getByText('Backend 2026')).toBeInTheDocument())
    expect(screen.getByText('Deleted CV')).toBeInTheDocument()
    expect(screen.queryByText(CV_DELETED)).toBeNull()
  })
})
