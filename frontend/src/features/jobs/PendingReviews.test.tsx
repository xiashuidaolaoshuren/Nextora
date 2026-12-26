import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { AssessmentPanels } from '../matching/AssessmentPanels'
import { WorkRightsEditor } from './ConditionEditors'
import type { Job } from './jobVm'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const REVIEW_ID = '44444444-4444-4444-8444-444444444444'
const RAW = 'Applicants must hold a valid HKID.'

function jobWith(extra: Record<string, unknown>): Job {
  return {
    id: JOB_ID,
    status: 'needs_review',
    createdAt: '2026-11-20T08:00:00Z',
    updatedAt: '2026-11-20T08:00:00Z',
    rawText: RAW,
    requirements: [],
    languageRequirements: [],
    workRightsRestrictions: [],
    graduationConditions: [],
    experienceCaps: [],
    requirementsRevision: 1,
    fieldOrigins: {},
    reviews: [],
    ...extra,
  } as unknown as Job
}

const pendingReview = {
  field: 'workRightsRestrictions',
  origin: 'extracted',
  reviewState: 'needs_review',
  quoteStatus: 'verified',
  quote: RAW,
  span: { start: 0, end: RAW.length },
  reasonCode: 'QUOTE_MISMATCHES_CONDITION',
  itemId: REVIEW_ID,
  proposal: { kind: 'work_rights', text: 'Work permission' },
}

const pendingJob = jobWith({ reviews: [pendingReview] })

describe('pending list suggestions', () => {
  it('shows a pending condition suggestion beside the condition list and dismisses it explicitly', async () => {
    const api = installMockApi()
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: jobWith({ reviews: [] }) }))
    renderAt(<WorkRightsEditor job={pendingJob} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })

    const pending = screen.getByLabelText('Unreviewed suggestions')
    expect(within(pending).getByText('“Applicants must hold a valid HKID.”')).toBeInTheDocument()
    expect(
      within(pending).getByText('Verified in the original text — review this suggestion before relying on it.'),
    ).toBeInTheDocument()

    fireEvent.click(within(pending).getByRole('button', { name: 'Dismiss suggestion: Applicants must hold a valid HKID.' }))

    await waitFor(() => {
      expect(api.requests.filter((request) => request.method === 'PATCH')).toHaveLength(1)
    })
    expect(api.requests.find((request) => request.method === 'PATCH')?.body).toEqual({
      dismissReviewIds: [REVIEW_ID],
    })
  })

  it('adds a condition without dismissing any pending suggestion', async () => {
    const api = installMockApi()
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({
      body: jobWith({
        workRightsRestrictions: [{ id: '66666666-6666-4666-8666-666666666666', kind: 'permanent_residency', timing: 'current', origin: 'manual' }],
        reviews: [pendingReview],
      }),
    }))
    renderAt(<WorkRightsEditor job={pendingJob} />, {
      path: `/jobs/${JOB_ID}`,
      routePattern: '/jobs/:jobId',
    })

    fireEvent.click(screen.getByRole('button', { name: 'Add work rights condition' }))
    await waitFor(() => {
      expect(api.requests.filter((request) => request.method === 'PATCH')).toHaveLength(1)
    })
    expect(api.requests.find((request) => request.method === 'PATCH')?.body).toEqual({
      workRightsRestrictions: [{ kind: 'permanent_residency', timing: 'current' }],
    })
    expect(screen.getByLabelText('Unreviewed suggestions')).toBeInTheDocument()
  })

  it('marks an unverified pending suggestion as not found in the original text', () => {
    const unverified = jobWith({ reviews: [{ ...pendingReview, quoteStatus: 'unverified', quote: 'Invented quote' }] })
    renderAt(<WorkRightsEditor job={unverified} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
    const pending = screen.getByLabelText('Unreviewed suggestions')
    expect(within(pending).getByText('“Invented quote”')).toBeInTheDocument()
    expect(within(pending).getByText('Not found in the original text')).toBeInTheDocument()
  })
})

describe('pending eligibility proposals', () => {
  it('offers Dismiss on a proposal row and sends its review id', async () => {
    const api = installMockApi()
    const match = {
      jobId: JOB_ID,
      rulesVersion: 'v3',
      assessedAt: '2026-11-20T08:00:00Z',
      assessmentDate: '2026-11-20',
      fit: {
        state: 'not_run',
        refreshing: false,
        inputRevision: { jobRequirementsRevision: 0, confirmedEvidenceRevision: 0 },
        refreshSequence: 0,
        mappings: [],
      },
      eligibility: [
        {
          dimension: 'work_rights',
          status: 'unknown',
          reasonCode: 'QUOTE_MISMATCHES_CONDITION',
          conditionId: REVIEW_ID,
          sourceOrigin: 'extracted',
          quoteStatus: 'verified',
        },
      ],
      preferences: [],
    }
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: match }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: jobWith({ reviews: [] }) }))
    renderAt(<AssessmentPanels job={pendingJob} />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })

    const dismiss = await screen.findByRole('button', { name: 'Dismiss suggestion: Applicants must hold a valid HKID.' })
    fireEvent.click(dismiss)

    await waitFor(() => {
      expect(api.requests.filter((request) => request.method === 'PATCH')).toHaveLength(1)
    })
    expect(api.requests.find((request) => request.method === 'PATCH')?.body).toEqual({
      dismissReviewIds: [REVIEW_ID],
    })
  })
})
