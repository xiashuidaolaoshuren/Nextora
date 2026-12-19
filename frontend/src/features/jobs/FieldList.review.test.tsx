import { fireEvent, screen, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { FieldList } from './FieldList'
import type { Job } from './jobVm'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const RAW = 'Harbourline Bank hires through a recruiter.'

function jobWith(extra: Record<string, unknown>): Job {
  return {
    id: JOB_ID,
    status: 'needs_review',
    createdAt: '2026-11-20T08:00:00Z',
    updatedAt: '2026-11-20T08:00:00Z',
    rawText: RAW,
    requirements: [],
    languageRequirements: [],
    requirementsRevision: 1,
    fieldOrigins: {},
    reviews: [],
    ...extra,
  } as unknown as Job
}

function renderFields(job: Job, onShowSource = vi.fn()) {
  installMockApi()
  renderAt(<FieldList job={job} onShowSource={onShowSource} />, {
    path: `/jobs/${JOB_ID}`,
    routePattern: '/jobs/:jobId',
  })
  return onShowSource
}

function row(label: string) {
  const labelCell = screen.getByText(label, { selector: '.f-label' })
  return labelCell.closest('.field-row') as HTMLElement
}

describe('field rows show where a value came from', () => {
  it('tags an extracted, a user-edited and a manual field with its origin', () => {
    renderFields(
      jobWith({
        title: 'Analyst',
        hiringCompany: 'Harbourline Bank',
        fieldOrigins: { title: 'extracted', hiringCompany: 'user_edited', district: 'manual' },
        district: 'Central',
      }),
    )

    expect(within(row('Title')).getByText('Extracted')).toBeInTheDocument()
    expect(within(row('Hiring company')).getByText('You edited')).toBeInTheDocument()
    expect(within(row('District')).getByText('Manual')).toBeInTheDocument()
  })

  it('offers a quote button only for a verified span, and names the field in its label', () => {
    const onShowSource = renderFields(
      jobWith({
        posterType: 'recruiter',
        fieldOrigins: { posterType: 'extracted' },
        reviews: [
          {
            field: 'posterType',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'through a recruiter',
            span: { start: 27, end: 46 },
            reasonCode: 'AMBIGUOUS_ATTRIBUTION',
            itemId: null,
          },
        ],
      }),
    )

    const posterType = row('Poster type')
    expect(within(posterType).getByText('Needs review')).toBeInTheDocument()
    fireEvent.click(within(posterType).getByRole('button', { name: 'Show Poster type quote in the original text' }))
    expect(onShowSource).toHaveBeenCalledWith('posterType')
  })

  it('does not flag an accepted field with a verified quote as needing review', () => {
    renderFields(
      jobWith({
        title: 'Junior Data Analyst',
        fieldOrigins: { title: 'extracted' },
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'accepted',
            quoteStatus: 'verified',
            quote: 'Junior Data Analyst',
            span: { start: 8, end: 27 },
            reasonCode: null,
            itemId: null,
          },
        ],
      }),
    )

    const title = row('Title')
    expect(within(title).queryByText('Needs review')).toBeNull()
    expect(within(title).getByRole('button', { name: 'Show Title quote in the original text' })).toBeInTheDocument()
  })

  it('shows an unverified quote as not found, with no button and no highlight', () => {
    renderFields(
      jobWith({
        salary: 'HK$20,000',
        fieldOrigins: { salaryMinHkdMonthly: 'extracted' },
        reviews: [
          {
            field: 'salary',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'unverified',
            quote: 'HK$20,000 a month',
            span: null,
            reasonCode: 'QUOTE_NOT_VERBATIM',
            itemId: null,
          },
        ],
      }),
    )

    const salary = row('Salary range (HKD)')
    expect(within(salary).getByText('Not found in the original text')).toBeInTheDocument()
    expect(within(salary).queryByRole('button', { name: /quote/i })).toBeNull()
  })
})
