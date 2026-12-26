import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobDetailPage } from './JobDetailPage'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const RAW = 'Harbourline Bank hires through a recruiter.\nApply by email.'
const QUOTE = 'recruiter'
const START = RAW.indexOf(QUOTE)

const job = {
  id: JOB_ID,
  title: 'Analyst',
  hiringCompany: 'Harbourline Bank',
  status: 'needs_review',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
  rawText: RAW,
  fieldOrigins: { posterType: 'extracted' },
  requirementsRevision: 1,
  requirements: [],
  languageRequirements: [],
  reviews: [
    {
      field: 'posterType',
      origin: 'extracted',
      reviewState: 'needs_review',
      quoteStatus: 'verified',
      quote: QUOTE,
      span: { start: START, end: START + QUOTE.length },
      reasonCode: 'AMBIGUOUS_ATTRIBUTION',
      itemId: null,
    },
  ],
}

function renderPage(overrides: Record<string, unknown> = job) {
  const api = installMockApi()
  api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: overrides }))
  api.on('GET', `/jobs/${JOB_ID}/match`, () => ({
    body: { jobId: JOB_ID, rulesVersion: 'v1', assessedAt: '2026-11-20T08:00:00Z', assessmentDate: '2026-11-20', fit: { state: 'not_run', refreshing: false, inputRevision: { jobRequirementsRevision: 0, confirmedEvidenceRevision: 0 }, refreshSequence: 0, mappings: [] }, eligibility: [], preferences: [] },
  }))
  api.on('GET', '/profile', () => ({
    body: { workPermission: null, hongKongPermanentResident: null, sponsorshipToStart: null, languages: [], graduationDates: [], fullTimeExperienceMonths: null },
  }))
  renderAt(<JobDetailPage />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
}

const quoteButton = () => screen.findByRole('button', { name: 'Show Poster type quote in the original text' })

describe('showing shared salary source spans', () => {
  it('returns focus to the exact bound control when both salary bounds share one quote', async () => {
    const raw = 'Pay HK$30,000 a month.'
    const start = raw.indexOf('HK$30,000')
    const shared = {
      ...job,
      rawText: raw,
      salaryMinHkdMonthly: 30000,
      salaryMaxHkdMonthly: 30000,
      fieldOrigins: { salaryMinHkdMonthly: 'extracted', salaryMaxHkdMonthly: 'extracted' },
      reviews: ['salaryMinHkdMonthly', 'salaryMaxHkdMonthly'].map((field, index) => ({
        field,
        origin: 'extracted',
        reviewState: 'accepted',
        quoteStatus: 'verified',
        quote: 'HK$30,000',
        span: { start, end: start + 9 },
        reasonCode: null,
        itemId: null,
        index,
      })),
    }
    renderPage(shared)
    const maxButton = await screen.findByRole('button', { name: 'Show maximum salary quote in the original text' })
    fireEvent.click(maxButton)
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).not.toBeNull())
    expect(document.querySelector('mark.quote.is-hl')?.textContent).toBe('HK$30,000')
    expect(screen.getByRole('status')).toHaveTextContent('Showing quote for Salary range (HKD)')

    fireEvent.keyDown(document.activeElement as HTMLElement, { key: 'Escape' })
    await waitFor(() => expect(maxButton).toHaveFocus())
    expect(document.querySelector('mark.quote.is-hl')).toBeNull()
  })
})

describe('showing a verified quote in the original text', () => {
  it('highlights exactly the server span, moves focus to it and announces it', async () => {
    renderPage()
    fireEvent.click(await quoteButton())

    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).not.toBeNull())
    const mark = document.querySelector('mark.quote.is-hl') as HTMLElement
    expect(mark.textContent).toBe(QUOTE)
    expect(document.activeElement).toBe(mark)
    expect(screen.getByRole('status')).toHaveTextContent('Showing quote for Poster type')
  })

  it('returns focus to the quote control after Escape clears the highlight', async () => {
    renderPage()
    const button = await quoteButton()
    fireEvent.click(button)
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).not.toBeNull())

    fireEvent.keyDown(document.activeElement as HTMLElement, { key: 'Escape' })
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).toBeNull())
    expect(button).toHaveFocus()
  })

  it('clears the highlight on Escape', async () => {
    renderPage()
    fireEvent.click(await quoteButton())
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).not.toBeNull())

    fireEvent.keyDown(document.activeElement as HTMLElement, { key: 'Escape' })
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).toBeNull())
  })

  it('returns focus to the quote button from the Back control', async () => {
    renderPage()
    const button = await quoteButton()
    fireEvent.click(button)
    await waitFor(() => expect(document.querySelector('mark.quote.is-hl')).not.toBeNull())

    fireEvent.click(screen.getByRole('button', { name: 'Back to Poster type' }))
    expect(document.activeElement).toBe(button)
    expect(document.querySelector('mark.quote.is-hl')).toBeNull()
  })
})
