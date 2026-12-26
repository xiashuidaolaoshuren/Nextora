import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi, type MockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobDetailPage } from './JobDetailPage'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const REVIEW_ID = '44444444-4444-4444-8444-444444444444'
const QUOTE = 'Good command of the relevant skill.'

function review(field: string, kind: string, quoteStatus = 'verified') {
  return {
    field,
    origin: 'extracted',
    reviewState: 'needs_review',
    quoteStatus,
    quote: QUOTE,
    reasonCode: 'QUOTE_MISMATCHES_CONDITION',
    itemId: REVIEW_ID,
    proposal: { kind, text: 'Proposed text' },
  }
}

function job(extra: Record<string, unknown>) {
  return {
    id: JOB_ID,
    status: 'needs_review',
    createdAt: '2026-11-20T08:00:00Z',
    updatedAt: '2026-11-20T08:00:00Z',
    rawText: QUOTE,
    requirements: [],
    languageRequirements: [],
    workRightsRestrictions: [],
    graduationConditions: [],
    experienceCaps: [],
    requirementsRevision: 1,
    fieldOrigins: {},
    reviews: [],
    ...extra,
  }
}

function match(dimension: string) {
  return {
    jobId: JOB_ID,
    rulesVersion: 'v4',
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
        dimension,
        status: 'unknown',
        reasonCode: 'QUOTE_MISMATCHES_CONDITION',
        conditionId: REVIEW_ID,
        sourceOrigin: 'extracted',
        quoteStatus: 'verified',
      },
    ],
    preferences: [],
  }
}

function setup(extra: Record<string, unknown>, dimension: string): MockApi {
  const api = installMockApi()
  api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job(extra) }))
  api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: match(dimension) }))
  api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))
  renderAt(<JobDetailPage />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
  return api
}

async function pendingList() {
  return screen.findByRole('group', { name: 'Unreviewed suggestions' })
}

function patches(api: MockApi) {
  return api.requests.filter((request) => request.method === 'PATCH')
}

const change = (label: string, value: string) =>
  fireEvent.change(within(screen.getByRole('group', { name: 'Add this condition' })).getByLabelText(label), {
    target: { value },
  })

const submit = () =>
  fireEvent.click(
    within(screen.getByRole('group', { name: 'Add this condition' })).getByRole('button', { name: 'Add condition' }),
  )

describe('using a suggestion from the editor list', () => {
  it.each([
    {
      field: 'languageRequirements',
      kind: 'language',
      existing: [{ id: 'a', language: 'english', level: 'fluent', origin: 'extracted', quotedSentence: 'Fluent English' }],
      fill: [['Language', 'cantonese'], ['Level', 'fluent']],
      expected: [
        { language: 'english', level: 'fluent', quotedSentence: 'Fluent English' },
        { language: 'cantonese', level: 'fluent', quotedSentence: QUOTE },
      ],
    },
    {
      field: 'workRightsRestrictions',
      kind: 'work_rights',
      existing: [],
      fill: [['Work rights requirement', 'work_permission']],
      expected: [{ kind: 'work_permission', quotedSentence: QUOTE }],
    },
    {
      field: 'graduationConditions',
      kind: 'graduation',
      existing: [],
      fill: [['Graduation window', 'cohort'], ['Graduation year', '2026']],
      expected: [{ acceptsExpected: false, windowKind: 'cohort', cohortYear: 2026, quotedSentence: QUOTE }],
    },
    {
      field: 'experienceCaps',
      kind: 'experience_cap',
      existing: [],
      fill: [['Maximum months', '24'], ['Experience scope', 'total_full_time']],
      expected: [{ maxMonths: 24, scope: 'total_full_time', quotedSentence: QUOTE }],
    },
  ])('adds a $kind condition and dismisses the suggestion in one request', async (row) => {
    const api = setup({ [row.field]: row.existing, reviews: [review(row.field, row.kind)] }, row.kind)

    fireEvent.click(within(await pendingList()).getByRole('button', { name: `Use suggestion: ${QUOTE}` }))

    // The app does not guess: nothing is chosen, so an empty form sends nothing.
    submit()
    expect(patches(api)).toHaveLength(0)

    for (const [label, value] of row.fill) change(label!, value!)
    submit()

    await waitFor(() => expect(patches(api)).toHaveLength(1))
    expect(patches(api)[0]!.body).toEqual({ [row.field]: row.expected, dismissReviewIds: [REVIEW_ID] })
  })

  it('does not send a quote that is not in the original text', async () => {
    const api = setup({ reviews: [review('experienceCaps', 'experience_cap', 'unverified')] }, 'experience_cap')

    fireEvent.click(within(await pendingList()).getByRole('button', { name: `Use suggestion: ${QUOTE}` }))
    change('Maximum months', '12')
    change('Experience scope', 'total_full_time')
    submit()

    await waitFor(() => expect(patches(api)).toHaveLength(1))
    expect(patches(api)[0]!.body).toEqual({
      experienceCaps: [{ maxMonths: 12, scope: 'total_full_time' }],
      dismissReviewIds: [REVIEW_ID],
    })
  })
})

describe('using a suggestion from the Eligibility row', () => {
  const extra = { reviews: [review('workRightsRestrictions', 'work_rights')] }

  async function rowButton() {
    const region = await screen.findByRole('region', { name: 'Eligibility' })
    return within(region).findByRole('button', { name: `Use suggestion: ${QUOTE}` })
  }

  it('opens the form, moves focus into it and returns focus on Cancel', async () => {
    const api = setup(extra, 'work_rights')
    const opener = await rowButton()

    fireEvent.click(opener)

    const form = screen.getByRole('group', { name: 'Add this condition' })
    await waitFor(() => expect(within(form).getByLabelText('Work rights requirement')).toHaveFocus())
    fireEvent.click(within(form).getByRole('button', { name: 'Cancel' }))

    expect(screen.queryByRole('group', { name: 'Add this condition' })).not.toBeInTheDocument()
    expect(opener).toHaveFocus()
    expect(patches(api)).toHaveLength(0)
  })

  it('keeps the form and the suggestion when saving fails', async () => {
    const api = setup(extra, 'work_rights')
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ status: 500, body: { code: 'INTERNAL_ERROR' } }))

    fireEvent.click(await rowButton())
    change('Work rights requirement', 'permanent_residency')
    submit()

    const form = screen.getByRole('group', { name: 'Add this condition' })
    await within(form).findByRole('alert')
    expect(within(form).getByLabelText('Work rights requirement')).toHaveValue('permanent_residency')
    expect(await pendingList()).toBeInTheDocument()
  })

  it('says the suggestion is unchecked and not yet compared', async () => {
    setup(extra, 'work_rights')
    const region = await screen.findByRole('region', { name: 'Eligibility' })

    expect(
      await within(region).findByText('Suggested from the ad. Not checked until you confirm it.'),
    ).toBeInTheDocument()
    expect(within(region).getByText('Not compared yet')).toBeInTheDocument()
    expect(within(region).getByText('We could not turn this sentence into a condition we can check.')).toBeInTheDocument()
  })
})
