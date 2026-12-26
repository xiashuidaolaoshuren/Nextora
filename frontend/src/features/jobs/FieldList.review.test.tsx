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
            span: { start: 23, end: 42 },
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
        rawText: 'Hiring Junior Data Analyst.',
        title: 'Junior Data Analyst',
        fieldOrigins: { title: 'extracted' },
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'accepted',
            quoteStatus: 'verified',
            quote: 'Junior Data Analyst',
            span: { start: 7, end: 26 },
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

  it('shows a verified suggestion that needs review as verified, not missing, and still links its span', () => {
    renderFields(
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
            span: { start: 23, end: 42 },
            reasonCode: 'AMBIGUOUS_ATTRIBUTION',
            itemId: null,
          },
        ],
      }),
    )

    const posterType = row('Poster type')
    expect(within(posterType).getByText('Verified in the original text — review this suggestion before relying on it.')).toBeInTheDocument()
    expect(within(posterType).queryByText('Not found in the original text')).toBeNull()
    expect(within(posterType).getByRole('button', { name: 'Show Poster type quote in the original text' })).toBeInTheDocument()
  })

  it('does not offer navigation for a verified quote with a missing or unusable span', () => {
    renderFields(
      jobWith({
        title: 'Analyst',
        fieldOrigins: { title: 'extracted' },
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'accepted',
            quoteStatus: 'verified',
            quote: 'Analyst',
            span: { start: 0, end: 999 },
            reasonCode: null,
            itemId: null,
          },
        ],
      }),
    )

    const title = row('Title')
    expect(within(title).getByText('This quote was verified, but its exact position is unavailable.')).toBeInTheDocument()
    expect(within(title).queryByRole('button', { name: /quote in the original text/i })).toBeNull()
  })

  it('shows a missing source quote separately from an unverified one', () => {
    renderFields(
      jobWith({
        title: 'Analyst',
        fieldOrigins: { title: 'extracted' },
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'accepted',
            quoteStatus: 'none',
            quote: null,
            span: null,
            reasonCode: null,
            itemId: null,
          },
        ],
      }),
    )

    const title = row('Title')
    expect(within(title).getByText('No source quote was found for this field.')).toBeInTheDocument()
    expect(within(title).queryByText('Not found in the original text')).toBeNull()
    expect(within(title).queryByRole('button', { name: /quote in the original text/i })).toBeNull()
  })

  it('shows an unverified quote as not found, with no button and no highlight', () => {
    renderFields(
      jobWith({
        salaryMinHkdMonthly: 20000,
        fieldOrigins: { salaryMinHkdMonthly: 'extracted' },
        reviews: [
          {
            field: 'salaryMinHkdMonthly',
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

  it('shows a verified rejected enum suggestion in its localized label with the reason it was held back', () => {
    renderFields(
      jobWith({
        posterType: null,
        reviews: [
          {
            field: 'posterType',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'through a recruiter',
            span: { start: 23, end: 42 },
            reasonCode: 'QUOTE_MISMATCHES_VALUE',
            itemId: null,
            proposal: 'recruiter',
          },
        ],
      }),
    )

    const posterType = row('Poster type')
    expect(within(posterType).getByText('Suggested value: Recruiter')).toBeInTheDocument()
    expect(within(posterType).getByText('The source quote does not clearly support this value.')).toBeInTheDocument()
    expect(
      within(posterType).getByText('Verified in the original text — review this suggestion before relying on it.'),
    ).toBeInTheDocument()
  })

  it('shows an unsupported raw suggestion value instead of hiding it', () => {
    renderFields(
      jobWith({
        posterType: null,
        reviews: [
          {
            field: 'posterType',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'through a recruiter',
            span: { start: 23, end: 42 },
            reasonCode: 'INVALID_EXTRACTED_VALUE',
            itemId: null,
            proposal: 'Recruitment agency',
          },
        ],
      }),
    )

    const posterType = row('Poster type')
    expect(within(posterType).getByText('Suggested value: Recruitment agency')).toBeInTheDocument()
    expect(within(posterType).getByText('The suggested value is not in a supported format.')).toBeInTheDocument()
  })

  it('shows an unverified suggestion with its quote and not-found notice', () => {
    renderFields(
      jobWith({
        title: null,
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'unverified',
            quote: 'Invented title',
            span: null,
            reasonCode: 'UNVERIFIED_QUOTE',
            itemId: null,
            proposal: 'Model Title',
          },
        ],
      }),
    )

    const title = row('Title')
    expect(within(title).getByText('Suggested value: Model Title')).toBeInTheDocument()
    expect(within(title).getByText('“Invented title”')).toBeInTheDocument()
    expect(within(title).getByText('Not found in the original text')).toBeInTheDocument()
  })

  it('keeps the Candidate title while showing the suggested replacement and why it was not applied', () => {
    renderFields(
      jobWith({
        title: 'My Title',
        fieldOrigins: { title: 'manual' },
        reviews: [
          {
            field: 'title',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'Harbourline Bank',
            span: { start: 0, end: 15 },
            reasonCode: 'CANDIDATE_PROTECTED',
            itemId: null,
            proposal: 'Model Title',
          },
        ],
      }),
    )

    const title = row('Title')
    expect(within(title).getByText('My Title')).toBeInTheDocument()
    expect(within(title).getByText('Manual')).toBeInTheDocument()
    expect(within(title).getByText('Suggested value: Model Title')).toBeInTheDocument()
    expect(within(title).getByText('Your own entry is kept. This suggestion is not applied.')).toBeInTheDocument()
  })

  it('formats a suggested deadline date in the active locale', () => {
    renderFields(
      jobWith({
        deadline: null,
        reviews: [
          {
            field: 'deadline',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'Harbourline Bank',
            span: { start: 0, end: 15 },
            reasonCode: 'QUOTE_MISMATCHES_VALUE',
            itemId: null,
            proposal: '2027-01-15',
          },
        ],
      }),
    )

    expect(within(row('Deadline')).getByText('Suggested value: 15 Jan 2027')).toBeInTheDocument()
  })

  it('identifies minimum and maximum salary proposals separately when the range was invalid', () => {
    renderFields(
      jobWith({
        salaryMinHkdMonthly: null,
        salaryMaxHkdMonthly: null,
        reviews: [
          {
            field: 'salaryMinHkdMonthly',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'Harbourline Bank',
            span: { start: 0, end: 15 },
            reasonCode: 'INVALID_SALARY_RANGE',
            itemId: null,
            proposal: 20000,
          },
          {
            field: 'salaryMaxHkdMonthly',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote: 'Harbourline Bank',
            span: { start: 0, end: 15 },
            reasonCode: 'INVALID_SALARY_RANGE',
            itemId: null,
            proposal: 24000,
          },
        ],
      }),
    )

    const salary = row('Salary range (HKD)')
    expect(within(salary).getByText('Suggested minimum salary (HKD): 20,000')).toBeInTheDocument()
    expect(within(salary).getByText('Suggested maximum salary (HKD): 24,000')).toBeInTheDocument()
    expect(
      within(salary).getAllByText('The suggested salary minimum is higher than the maximum, so neither was applied.'),
    ).toHaveLength(2)
  })

  it('shows separate salary-bound origins and bound-specific source controls', () => {
    const raw = 'Pay HK$30,000 a month.'
    const onShowSource = renderFields(
      jobWith({
        rawText: raw,
        salaryMinHkdMonthly: 20000,
        salaryMaxHkdMonthly: 30000,
        fieldOrigins: { salaryMinHkdMonthly: 'manual', salaryMaxHkdMonthly: 'extracted' },
        reviews: [
          {
            field: 'salaryMaxHkdMonthly',
            origin: 'extracted',
            reviewState: 'accepted',
            quoteStatus: 'verified',
            quote: 'HK$30,000',
            span: { start: raw.indexOf('HK$30,000'), end: raw.indexOf('HK$30,000') + 9 },
            reasonCode: null,
            itemId: null,
          },
        ],
      }),
    )

    const salary = row('Salary range (HKD)')
    expect(within(salary).getByText('Minimum salary · Manual')).toBeInTheDocument()
    expect(within(salary).getByText('Maximum salary · Extracted')).toBeInTheDocument()
    expect(within(salary).queryByRole('button', { name: 'Show minimum salary quote in the original text' })).toBeNull()
    fireEvent.click(within(salary).getByRole('button', { name: 'Show maximum salary quote in the original text' }))
    expect(onShowSource).toHaveBeenCalledWith('salaryMaxHkdMonthly')
  })
})
