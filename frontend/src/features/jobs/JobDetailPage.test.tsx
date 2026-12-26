import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobDetailPage } from './JobDetailPage'

const JOB_ID = '22222222-2222-4222-8222-222222222222'
const rawText = '第一行 數據分析\n\n  Indented line with trailing space  \n<b>literal</b> & more'

const job = (overrides: Record<string, unknown>) => ({
  id: JOB_ID,
  title: 'Analyst',
  hiringCompany: 'Acme',
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
  fieldOrigins: {},
  requirementsRevision: 1,
  requirements: [],
  languageRequirements: [],
  ...overrides,
})

function renderJob() {
  return renderAt(<JobDetailPage />, { path: `/jobs/${JOB_ID}`, routePattern: '/jobs/:jobId' })
}

const matchBody = {
  jobId: JOB_ID,
  rulesVersion: 'v1',
  assessedAt: '2026-11-20T08:00:00Z',
  assessmentDate: '2026-11-20',
  fit: { state: 'not_run', refreshing: false, inputRevision: { jobRequirementsRevision: 0, confirmedEvidenceRevision: 0 }, refreshSequence: 0, mappings: [] },
  eligibility: [{ dimension: 'language', status: 'unknown', reasonCode: 'JOB_CONDITION_NOT_STATED' }],
  preferences: [{ dimension: 'district', status: 'unknown', reasonCode: 'PROFILE_PREFERENCE_MISSING' }],
}

const emptyProfile = {
  workPermission: null,
  hongKongPermanentResident: null,
  sponsorshipToStart: null,
  languages: [],
  graduationDates: [],
  fullTimeExperienceMonths: null,
}

const missingWorkPermission = {
  ...matchBody,
  eligibility: [
    { dimension: 'work_rights', status: 'unknown', reasonCode: 'PROFILE_FACT_MISSING', profileField: 'workPermission' },
  ],
}

const passingWorkPermission = {
  ...matchBody,
  eligibility: [{ dimension: 'work_rights', status: 'pass', reasonCode: 'ELIGIBILITY_MET', profileField: 'workPermission', profileValue: 'yes' }],
}

describe('JobDetailPage in-place answers', () => {
  it('answers a missing work-permission fact on the Job page and refreshes the check', async () => {
    const api = installMockApi()
    let profile: Record<string, unknown> = { ...emptyProfile }
    let answered = false
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: answered ? passingWorkPermission : missingWorkPermission }))
    api.on('GET', '/profile', () => ({ body: profile }))
    api.on('PATCH', '/profile', () => {
      answered = true
      profile = { ...profile, workPermission: 'yes' }
      return { body: profile }
    })

    renderJob()

    fireEvent.click(await screen.findByRole('button', { name: 'Yes, without restrictions' }))

    await screen.findByText('Meets · advisory')
    const patch = api.requests.find((request) => request.method === 'PATCH' && request.path === '/profile')
    expect(patch?.body).toEqual({ workPermission: 'yes' })
  })
})

describe('JobDetailPage language answer', () => {
  it('sets a missing English level in place and refreshes the check', async () => {
    const api = installMockApi()
    let profile: Record<string, unknown> = { ...emptyProfile }
    let answered = false
    const missingEnglish = {
      ...matchBody,
      eligibility: [
        {
          dimension: 'language',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'languages',
          jobValue: { language: 'english', level: 'fluent' },
        },
      ],
    }
    const passingEnglish = {
      ...matchBody,
      eligibility: [{ dimension: 'language', status: 'pass', reasonCode: 'ELIGIBILITY_MET', profileField: 'languages' }],
    }
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: answered ? passingEnglish : missingEnglish }))
    api.on('GET', '/profile', () => ({ body: profile }))
    api.on('PATCH', '/profile', (req) => {
      answered = true
      profile = { ...profile, languages: (req.body as { languages: unknown[] }).languages }
      return { body: profile }
    })

    renderJob()

    fireEvent.change(await screen.findByRole('combobox', { name: 'Your English level' }), {
      target: { value: 'fluent' },
    })

    await screen.findByText('Meets · advisory')
    const patch = api.requests.find((request) => request.method === 'PATCH' && request.path === '/profile')
    expect(patch?.body).toEqual({ languages: [{ language: 'English', level: 'fluent' }] })
  })
})

describe('JobDetailPage degree link and explain-only rows', () => {
  it('links a missing graduation date to the Profile degree section', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({
      body: {
        ...matchBody,
        eligibility: [
          {
            dimension: 'graduation',
            status: 'unknown',
            reasonCode: 'PROFILE_FACT_MISSING',
            profileField: 'graduationDates',
          },
        ],
      },
    }))
    api.on('GET', '/profile', () => ({ body: { ...emptyProfile } }))

    renderJob()

    const link = await screen.findByRole('link', { name: 'Add your graduation date' })
    expect(link).toHaveAttribute('href', '/profile#degrees')
  })

  it('shows no answer control for a restricted permission, which only explains', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({
      body: {
        ...matchBody,
        eligibility: [
          {
            dimension: 'work_rights',
            status: 'unknown',
            reasonCode: 'RESTRICTED_WORK_PERMISSION_UNESTABLISHED',
            profileField: 'workPermission',
            profileValue: 'yes_with_restrictions',
          },
        ],
      },
    }))
    api.on('GET', '/profile', () => ({ body: { ...emptyProfile, workPermission: 'yes_with_restrictions' } }))

    renderJob()

    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    expect(within(eligibility).queryByRole('button', { name: 'Yes, without restrictions' })).not.toBeInTheDocument()
    expect(within(eligibility).queryByRole('combobox')).not.toBeInTheDocument()
    expect(within(eligibility).queryByRole('link')).not.toBeInTheDocument()
  })
})

describe('JobDetailPage experience answer', () => {
  it('saves "I have none" as a real zero and refreshes the cap check', async () => {
    const api = installMockApi()
    let profile: Record<string, unknown> = { ...emptyProfile }
    let answered = false
    const missingExperience = {
      ...matchBody,
      eligibility: [
        {
          dimension: 'experience_cap',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'fullTimeExperienceMonths',
          jobValue: 24,
        },
      ],
    }
    const passingExperience = {
      ...matchBody,
      eligibility: [{ dimension: 'experience_cap', status: 'pass', reasonCode: 'ELIGIBILITY_MET', profileField: 'fullTimeExperienceMonths' }],
    }
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: answered ? passingExperience : missingExperience }))
    api.on('GET', '/profile', () => ({ body: profile }))
    api.on('PATCH', '/profile', () => {
      answered = true
      profile = { ...profile, fullTimeExperienceMonths: 0 }
      return { body: profile }
    })

    renderJob()

    fireEvent.click(await screen.findByRole('button', { name: 'I have none' }))

    await screen.findByText('Meets · advisory')
    const patch = api.requests.find((request) => request.method === 'PATCH' && request.path === '/profile')
    expect(patch?.body).toEqual({ fullTimeExperienceMonths: 0 })
  })
})

describe('JobDetailPage eligibility values', () => {
  const CONDITION_ID = '77777777-7777-4777-8777-777777777777'

  // Renders one Eligibility row from the server and returns its list item.
  async function renderRow(row: Record<string, unknown>, jobOverrides: Record<string, unknown> = {}) {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line', ...jobOverrides }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: { ...matchBody, eligibility: [row] } }))
    api.on('GET', '/profile', () => ({ body: { ...emptyProfile } }))
    renderJob()
    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    return within(eligibility).getAllByRole('listitem')[0]
  }

  it('shows the Candidate language level a language check used', async () => {
    const item = await renderRow({
      dimension: 'language',
      status: 'fail',
      reasonCode: 'LANGUAGE_LEVEL_BELOW_REQUIRED',
      profileField: 'languages',
      jobValue: { language: 'english', level: 'fluent' },
      profileValue: { language: 'english', level: 'proficient' },
    })
    expect(within(item).getByText('Proficient')).toBeInTheDocument()
    expect(within(item).queryByText('Not something your profile covers')).not.toBeInTheDocument()
  })

  it.each([
    [0, 'None'],
    [27, '2 years 3 months'],
    [12, '1 year'],
    [5, '5 months'],
  ])('shows %i months of experience as "%s"', async (months, text) => {
    const item = await renderRow({
      dimension: 'experience_cap',
      status: 'pass',
      reasonCode: 'ELIGIBILITY_MET',
      profileField: 'fullTimeExperienceMonths',
      jobValue: 36,
      profileValue: months,
    })
    expect(within(item).getByText(text)).toBeInTheDocument()
  })

  it.each([
    [{ degreeLevel: 'bachelor', status: 'completed', year: 2025, month: 6 }, "Bachelor's, completed June 2025"],
    [{ degreeLevel: 'master', status: 'expected', year: 2027, month: 6, day: 15 }, "Master's, expected 15 June 2027"],
  ])('shows the degree a graduation check used', async (profileValue, text) => {
    const item = await renderRow({
      dimension: 'graduation',
      status: 'pass',
      reasonCode: 'ELIGIBILITY_MET',
      profileField: 'graduationDates',
      basis: 'assessment_date',
      referenceDate: '2026-11-20',
      jobValue: 'relative',
      profileValue,
    })
    expect(within(item).getByText(text)).toBeInTheDocument()
  })

  it('names each language row with the language as the Job wrote it', async () => {
    const englishId = '55555555-5555-4555-8555-555555555555'
    const cantoneseId = '66666666-6666-4666-8666-666666666666'
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({
      body: job({
        rawText: 'Line',
        languageRequirements: [
          { id: englishId, origin: 'manual', language: 'English', level: 'fluent', quotedSentence: 'Fluent in English.' },
          { id: cantoneseId, origin: 'manual', language: 'Cantonese', level: 'fluent', quotedSentence: 'Fluent Cantonese.' },
        ],
      }),
    }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({
      body: {
        ...matchBody,
        eligibility: [
          { dimension: 'language', status: 'pass', reasonCode: 'ELIGIBILITY_MET', profileField: 'languages', conditionId: englishId },
          { dimension: 'language', status: 'pass', reasonCode: 'ELIGIBILITY_MET', profileField: 'languages', conditionId: cantoneseId },
        ],
      },
    }))
    api.on('GET', '/profile', () => ({ body: { ...emptyProfile } }))
    renderJob()
    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    expect(within(eligibility).getAllByRole('heading', { level: 4 }).map((h) => h.textContent)).toEqual([
      'Language · English',
      'Language · Cantonese',
    ])
  })

  it.each([
    [
      'language',
      { languageRequirements: [{ id: CONDITION_ID, origin: 'manual', language: 'English', level: 'fluent' }] },
      'English, Fluent',
    ],
    [
      'experience_cap',
      { experienceCaps: [{ id: CONDITION_ID, origin: 'manual', maxMonths: 24, scope: 'total_full_time' }] },
      'At most 2 years of full-time experience',
    ],
    [
      'graduation',
      { graduationConditions: [{ id: CONDITION_ID, origin: 'manual', acceptsExpected: false, windowKind: 'relative', relativeMonths: 24 }] },
      'Graduated within the last 24 months',
    ],
    [
      'graduation',
      { graduationConditions: [{ id: CONDITION_ID, origin: 'manual', acceptsExpected: false, windowKind: 'cohort', cohortYear: 2026 }] },
      '2026 graduates',
    ],
    [
      'work_rights',
      { workRightsRestrictions: [{ id: CONDITION_ID, origin: 'manual', kind: 'permanent_residency', timing: 'current' }] },
      'Hong Kong permanent residency',
    ],
  ])('describes a %s condition entered without a quote', async (dimension, conditions, text) => {
    const item = await renderRow(
      { dimension, status: 'unknown', reasonCode: 'PROFILE_FACT_MISSING', conditionId: CONDITION_ID },
      conditions,
    )
    expect(within(item).getByText(text)).toBeInTheDocument()
    expect(within(item).queryByText('Not stated in this job')).not.toBeInTheDocument()
  })

  it('treats a degree value it cannot read as not covered', async () => {
    const item = await renderRow({
      dimension: 'graduation',
      status: 'pass',
      reasonCode: 'ELIGIBILITY_MET',
      profileField: 'graduationDates',
      profileValue: { degreeLevel: 'diploma', status: 'completed', year: 2025, month: 6 },
    })
    expect(within(item).getByText('Not something your profile covers')).toBeInTheDocument()
  })
})

describe('JobDetailPage rejected extracted conditions', () => {
  it('shows supplied source verification and reason instead of calling the condition not stated', async () => {
    const api = installMockApi()
    const quote = 'Permanent residency or valid HKID.'
    const raw = `Requirements: ${quote}`
    api.on('GET', `/jobs/${JOB_ID}`, () => ({
      body: job({
        rawText: raw,
        workRightsRestrictions: [],
        reviews: [
          {
            field: 'workRightsRestrictions',
            origin: 'extracted',
            reviewState: 'needs_review',
            quoteStatus: 'verified',
            quote,
            span: { start: raw.indexOf(quote), end: raw.indexOf(quote) + quote.length },
            reasonCode: 'QUOTE_MISMATCHES_CONDITION',
            itemId: 'condition-from-review',
            proposal: { kind: 'work_rights', text: 'Permanent residency' },
          },
        ],
      }),
    }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({
      body: {
        ...matchBody,
        eligibility: [
          {
            dimension: 'work_rights',
            status: 'unknown',
            reasonCode: 'QUOTE_MISMATCHES_CONDITION',
            conditionId: 'condition-from-review',
            origin: 'extracted',
            quoteStatus: 'verified',
          },
        ],
      },
    }))
    api.on('GET', '/profile', () => ({ body: { ...emptyProfile } }))

    renderJob()

    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const region = screen.getByRole('region', { name: 'Eligibility' })
    const row = within(region).getByRole('listitem')
    expect(within(row).getByText('Unknown')).toBeInTheDocument()
    expect(within(row).getByText('Suggested from the ad. Not checked until you confirm it.')).toBeInTheDocument()
    expect(within(row).getByText('Verified in the original text')).toBeInTheDocument()
    expect(within(row).getByText('“Permanent residency or valid HKID.”')).toBeInTheDocument()
    expect(within(row).getByText('We could not turn this sentence into a condition we can check.')).toBeInTheDocument()
    expect(within(row).queryByText('Not stated in this job')).toBeNull()
  })
})

describe('JobDetailPage assessment panels', () => {
  it('shows advisory Eligibility and separate Preferences cards beside the Job', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: matchBody }))

    renderJob()

    // The loading placeholder is also named Eligibility, so wait for the loaded advisory text first.
    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    expect(within(eligibility).getByText('Advisory. Not legal advice or a hiring decision.')).toBeInTheDocument()
    const preferences = screen.getByRole('region', { name: 'Preferences' })
    expect(within(preferences).getByText('For your information only. Preferences never count for or against a job.')).toBeInTheDocument()
  })

  it('keeps the attempts area usable when the match fails', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ status: 500, body: { code: 'INTERNAL' } }))

    renderJob()

    expect(await screen.findByRole('button', { name: 'Retry' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Original text' })).toBeInTheDocument()
  })
})

describe('JobDetailPage unknown wording', () => {
  it('says we will not guess on an Unknown check, and not on a passing one', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: missingWorkPermission }))

    renderJob()

    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    expect(within(eligibility).getByText("We won't guess.")).toBeInTheDocument()
  })

  it('does not say we will not guess when the check passes', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', `/jobs/${JOB_ID}/match`, () => ({ body: passingWorkPermission }))

    renderJob()

    await screen.findByText('Advisory. Not legal advice or a hiring decision.')
    const eligibility = screen.getByRole('region', { name: 'Eligibility' })
    expect(within(eligibility).queryByText("We won't guess.")).not.toBeInTheDocument()
  })
})

describe('JobDetailPage original text', () => {
  it('shows the saved original text line for line, with no markup interpreted', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText, sourceUrl: 'https://example.test/job' }) }))

    const { container } = renderJob()

    const heading = await screen.findByRole('heading', { name: 'Original text' })
    const pane = heading.closest('section') as HTMLElement
    const lines = Array.from(pane.querySelectorAll('.orig-text p')).map((p) => p.textContent)
    expect(lines).toEqual(rawText.split('\n'))
    expect(container.querySelector('b')).toBeNull()
  })

  it('shows the source link as plain text that is never a live link or preview', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line', sourceUrl: 'https://example.test/job' }) }))

    renderJob()

    const heading = await screen.findByRole('heading', { name: 'Original text' })
    const pane = heading.closest('section') as HTMLElement
    expect(within(pane).getByText('https://example.test/job')).toBeInTheDocument()
    expect(pane.querySelector('a, img, iframe')).toBeNull()
  })

  it('says so when the Job was entered by hand and has no original text', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()

    expect(await screen.findByText('No original text saved. This Job was entered by hand.')).toBeInTheDocument()
  })
})

describe('JobDetailPage missing Job', () => {
  it('shows the cataloged not-found message and a way back to Jobs', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({
      status: 404,
      body: { type: 'about:blank', title: 'Not found', status: 404, code: 'NOT_FOUND' },
    }))

    renderJob()

    expect(await screen.findByRole('alert')).toHaveTextContent('That record could not be found.')
    expect(screen.getByRole('button', { name: 'Jobs' })).toBeInTheDocument()
  })
})

describe('JobDetailPage field editing', () => {
  const patches = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'PATCH' && r.path === `/jobs/${JOB_ID}`)

  it('edits one field in place and sends only that field', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ fieldOrigins: { title: 'manual' } }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ title: 'Corrected' }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Title' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Title' }), { target: { value: 'Corrected' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(patches(api)).toHaveLength(1))
    expect(patches(api)[0].body).toEqual({ fields: { title: 'Corrected' } })
    expect(await screen.findByRole('heading', { level: 1, name: 'Corrected' })).toBeInTheDocument()
  })

  it('clears a field with an explicit null when the input is emptied', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ district: 'Central' }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit District' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'District' }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(patches(api)).toHaveLength(1))
    expect(patches(api)[0].body).toEqual({ fields: { district: null } })
  })

  it('moves focus into the editor when a field is opened for editing', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Salary range (HKD)' }))

    expect(screen.getByRole('spinbutton', { name: 'Minimum salary (HKD)' })).toHaveFocus()
  })

  it('cancels with Escape without sending anything', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Title' }))
    const input = screen.getByRole('textbox', { name: 'Title' })
    fireEvent.change(input, { target: { value: 'Discarded' } })
    fireEvent.keyDown(input, { key: 'Escape' })

    expect(screen.queryByRole('textbox', { name: 'Title' })).not.toBeInTheDocument()
    expect(patches(api)).toHaveLength(0)
  })

  it('cancels a choice field with Escape too', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Work mode' }))
    fireEvent.keyDown(screen.getByRole('combobox', { name: 'Work mode' }), { key: 'Escape' })

    expect(screen.queryByRole('combobox', { name: 'Work mode' })).not.toBeInTheDocument()
    expect(patches(api)).toHaveLength(0)
  })

  it('returns focus to the row Edit button when the editor closes', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({}) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit District' }))
    fireEvent.keyDown(screen.getByRole('textbox', { name: 'District' }), { key: 'Escape' })

    expect(screen.getByRole('button', { name: 'Edit District' })).toHaveFocus()
  })

  it('shows a deadline as a formatted date with its hint, not the raw date', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ deadline: '2020-01-01' }) }))

    const { container } = renderJob()

    await screen.findByRole('button', { name: 'Edit Deadline' })
    const row = container.querySelector('#field-deadline') as HTMLElement
    expect(row).toHaveTextContent('1 Jan 2020')
    expect(row).toHaveTextContent('overdue by')
    expect(row).not.toHaveTextContent('2020-01-01')
  })

  it('shows an unset salary as not set when the server sends nulls', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ salaryMinHkdMonthly: null, salaryMaxHkdMonthly: null }) }))

    const { container } = renderJob()

    await screen.findByRole('button', { name: 'Edit Salary range (HKD)' })
    expect(container.querySelector('#field-salary')).toHaveTextContent('Not set yet')
  })

  it('shows a salary range error beside the salary row and keeps the editor open', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ salaryMinHkdMonthly: 20000, salaryMaxHkdMonthly: 30000 }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'fields.salaryMaxHkdMonthly', code: 'LESS_THAN_MIN' }],
      },
    }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Salary range (HKD)' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Minimum salary (HKD)' }), { target: { value: '40000' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))

    expect(await screen.findByText('The maximum salary must be at least the minimum.')).toBeInTheDocument()
    expect(screen.getByRole('spinbutton', { name: 'Minimum salary (HKD)' })).toBeInTheDocument()
  })
})

describe('JobDetailPage requirements and languages', () => {
  const R1 = '33333333-3333-4333-8333-333333333331'
  const R2 = '33333333-3333-4333-8333-333333333332'
  const requirements = [
    { id: R1, text: 'SQL', priority: 'must_have', origin: 'manual' },
    { id: R2, text: 'Excel', priority: 'nice_to_have', origin: 'manual' },
  ]
  const patchBodies = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'PATCH' && r.path === `/jobs/${JOB_ID}`).map((r) => r.body)

  it('changes one requirement priority and keeps every requirement id', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ requirements }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ requirements }) }))

    renderJob()
    const group = await screen.findByRole('group', { name: 'Importance of SQL' })
    fireEvent.click(within(group).getByRole('button', { name: 'Nice-to-have' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      requirements: [
        { id: R1, text: 'SQL', priority: 'nice_to_have' },
        { id: R2, text: 'Excel', priority: 'nice_to_have' },
      ],
    })
  })

  it('adds a requirement by hand as a new item after the existing ones', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ requirements }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ requirements }) }))

    renderJob()
    fireEvent.change(await screen.findByRole('textbox', { name: 'New requirement' }), { target: { value: 'Python' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add requirement' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    const sent = (patchBodies(api)[0] as { requirements: Array<Record<string, unknown>> }).requirements
    expect(sent.slice(0, 2)).toEqual([
      { id: R1, text: 'SQL', priority: 'must_have' },
      { id: R2, text: 'Excel', priority: 'nice_to_have' },
    ])
    expect(sent[2]).toEqual({ text: 'Python', priority: 'must_have' })
  })

  it('refuses a blank requirement locally and sends nothing', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ requirements }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Add requirement' }))

    expect(await screen.findByText('This field is required.')).toBeInTheDocument()
    expect(patchBodies(api)).toHaveLength(0)
  })

  it('edits one language while preserving sibling quotes and clearing only the edited quote', async () => {
    const languages = [
      { id: '44444444-4444-4444-8444-444444444441', language: 'English', level: 'fluent', quotedSentence: 'Fluent English required.', origin: 'extracted' },
      { id: '44444444-4444-4444-8444-444444444442', language: 'Mandarin', level: 'basic', quotedSentence: 'Basic Mandarin.', origin: 'extracted' },
    ]
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: languages }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: languages }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit English' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Edit language' }), { target: { value: 'Cantonese' } })
    fireEvent.change(screen.getByRole('combobox', { name: 'Edit level' }), { target: { value: 'conversational' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save language' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      languageRequirements: [
        { language: 'Cantonese', level: 'conversational' },
        { language: 'Mandarin', level: 'basic', quotedSentence: 'Basic Mandarin.' },
      ],
    })
  })

  it('keeps the language draft and shows a refused save', async () => {
    const languages = [
      { id: '44444444-4444-4444-8444-444444444441', language: 'English', level: 'fluent', origin: 'manual' },
    ]
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: languages }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({
      status: 400,
      body: { type: 'about:blank', title: 'Bad Request', status: 400, code: 'VALIDATION_FAILED', errors: [] },
    }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit English' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Edit language' }), { target: { value: 'Cantonese' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save language' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Check the highlighted fields and try again.')
    expect(screen.getByRole('textbox', { name: 'Edit language' })).toHaveValue('Cantonese')
  })

  it('removes a language requirement with the remaining quotes intact', async () => {
    const languages = [
      { id: '44444444-4444-4444-8444-444444444441', language: 'English', level: 'fluent', quotedSentence: 'Fluent English required.', origin: 'extracted' },
      { id: '44444444-4444-4444-8444-444444444442', language: 'Mandarin', level: 'basic', quotedSentence: 'Basic Mandarin.', origin: 'extracted' },
    ]
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: languages }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: languages }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove Mandarin' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      languageRequirements: [{ language: 'English', level: 'fluent', quotedSentence: 'Fluent English required.' }],
    })
  })

  it('adds a language requirement with its level as the full list', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: [] }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ languageRequirements: [] }) }))

    renderJob()
    fireEvent.change(await screen.findByRole('textbox', { name: 'Language' }), { target: { value: 'Mandarin' } })
    fireEvent.change(screen.getByRole('combobox', { name: 'Level' }), { target: { value: 'proficient' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({ languageRequirements: [{ language: 'Mandarin', level: 'proficient' }] })
  })
})

describe('JobDetailPage experience condition editor', () => {
  const E1 = '77777777-7777-4777-8777-777777777771'
  const E2 = '77777777-7777-4777-8777-777777777772'
  const conditions = [
    { id: E1, maxMonths: 24, scope: 'total_full_time', quotedSentence: 'No more than 2 years of full-time work experience.', origin: 'extracted' },
    { id: E2, maxMonths: 12, scope: 'total_full_time', origin: 'manual' },
  ]
  const patchBodies = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'PATCH' && r.path === `/jobs/${JOB_ID}`).map((r) => r.body)

  it('corrects an experience cap while preserving sibling quotes and scope', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit At most 2 years of full-time experience' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Maximum months' }), { target: { value: '36' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save experience condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      experienceCaps: [
        { maxMonths: 36, scope: 'total_full_time' },
        { maxMonths: 12, scope: 'total_full_time' },
      ],
    })
  })

  it('adds a zero-month cap with an explicit non-total scope', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))

    renderJob()
    fireEvent.change(await screen.findByRole('spinbutton', { name: 'Maximum months' }), { target: { value: '0' } })
    fireEvent.change(screen.getByRole('combobox', { name: 'Experience scope' }), { target: { value: 'other' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add experience condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      experienceCaps: [
        { maxMonths: 24, scope: 'total_full_time', quotedSentence: 'No more than 2 years of full-time work experience.' },
        { maxMonths: 12, scope: 'total_full_time' },
        { maxMonths: 0, scope: 'other' },
      ],
    })
  })

  it('removes one experience cap with the remaining quote intact', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ experienceCaps: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove At most 1 year of full-time experience' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      experienceCaps: [
        { maxMonths: 24, scope: 'total_full_time', quotedSentence: 'No more than 2 years of full-time work experience.' },
      ],
    })
  })
})

describe('JobDetailPage graduation condition editor', () => {
  const G1 = '66666666-6666-4666-8666-666666666661'
  const G2 = '66666666-6666-4666-8666-666666666662'
  const conditions = [
    {
      id: G1,
      acceptsExpected: false,
      windowKind: 'relative',
      relativeMonths: 24,
      degreeLevel: 'bachelor',
      referenceDate: '2026-09-01',
      origin: 'extracted',
      quotedSentence: 'Graduated within two years before 1 September 2026.',
    },
    {
      id: G2,
      acceptsExpected: false,
      windowKind: 'cohort',
      cohortYear: 2025,
      origin: 'extracted',
      quotedSentence: '2025 graduates only.',
    },
  ]
  const patchBodies = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'PATCH' && r.path === `/jobs/${JOB_ID}`).map((r) => r.body)

  it('corrects a relative graduation condition while preserving sibling and explicit reference', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Graduated within the last 24 months' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Months' }), { target: { value: '12' } })
    fireEvent.change(screen.getByRole('combobox', { name: 'Degree level' }), { target: { value: 'master' } })
    fireEvent.click(screen.getByRole('checkbox', { name: 'Accept expected graduation' }))
    fireEvent.change(screen.getByLabelText('Reference date'), { target: { value: '2026-08-31' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save graduation condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      graduationConditions: [
        {
          acceptsExpected: true,
          windowKind: 'relative',
          relativeMonths: 12,
          degreeLevel: 'master',
          referenceDate: '2026-08-31',
        },
        {
          acceptsExpected: false,
          windowKind: 'cohort',
          cohortYear: 2025,
          quotedSentence: '2025 graduates only.',
        },
      ],
    })
  })

  it('adds a cohort condition and clears fields that do not belong to the chosen window', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: [] }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: [] }) }))

    renderJob()
    fireEvent.change(await screen.findByRole('combobox', { name: 'Graduation window' }), { target: { value: 'cohort' } })
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Graduation year' }), { target: { value: '2027' } })
    fireEvent.change(screen.getByRole('combobox', { name: 'Degree level' }), { target: { value: 'master' } })
    fireEvent.click(screen.getByRole('checkbox', { name: 'Accept expected graduation' }))
    fireEvent.click(screen.getByRole('button', { name: 'Add graduation condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    const sent = (patchBodies(api)[0] as { graduationConditions: Array<Record<string, unknown>> }).graduationConditions
    expect(sent).toEqual([
      { acceptsExpected: true, windowKind: 'cohort', cohortYear: 2027, degreeLevel: 'master' },
    ])
  })

  it('keeps an unresolved named reference event when a condition is edited', async () => {
    const eventCondition = [
      {
        id: G1,
        acceptsExpected: false,
        windowKind: 'relative',
        relativeMonths: 24,
        referenceEvent: 'start_date',
        origin: 'extracted',
        quotedSentence: 'Graduated within two years before the start date.',
      },
    ]
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: eventCondition }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: eventCondition }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Graduated within the last 24 months' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Months' }), { target: { value: '18' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save graduation condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      graduationConditions: [
        { acceptsExpected: false, windowKind: 'relative', relativeMonths: 18, referenceEvent: 'start_date' },
      ],
    })
  })

  it('removes one graduation condition with the remaining quote intact', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ graduationConditions: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove 2025 graduates' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      graduationConditions: [
        {
          acceptsExpected: false,
          windowKind: 'relative',
          relativeMonths: 24,
          degreeLevel: 'bachelor',
          referenceDate: '2026-09-01',
          quotedSentence: 'Graduated within two years before 1 September 2026.',
        },
      ],
    })
  })
})

describe('JobDetailPage work-rights condition editor', () => {
  const WR1 = '55555555-5555-4555-8555-555555555551'
  const WR2 = '55555555-5555-4555-8555-555555555552'
  const conditions = [
    { id: WR1, kind: 'permanent_residency', timing: 'current', quotedSentence: 'Must be a permanent resident.', origin: 'extracted' },
    { id: WR2, kind: 'work_permission', timing: 'current', quotedSentence: 'Must have work permission.', origin: 'extracted' },
  ]
  const patchBodies = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method === 'PATCH' && r.path === `/jobs/${JOB_ID}`).map((r) => r.body)

  it('corrects a work-rights condition while preserving sibling quotes', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Edit Hong Kong permanent residency' }))
    fireEvent.change(screen.getByRole('combobox', { name: 'Edit work rights requirement' }), { target: { value: 'work_permission' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save work rights condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      workRightsRestrictions: [
        { kind: 'work_permission', timing: 'current' },
        { kind: 'work_permission', timing: 'current', quotedSentence: 'Must have work permission.' },
      ],
    })
  })

  it('adds a work-rights condition independently with timing', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))

    renderJob()
    fireEvent.change(await screen.findByRole('combobox', { name: 'Work rights requirement' }), { target: { value: 'no_sponsorship_now_or_future' } })
    fireEvent.change(screen.getByRole('textbox', { name: 'Timing' }), { target: { value: 'current' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add work rights condition' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      workRightsRestrictions: [
        { kind: 'permanent_residency', timing: 'current', quotedSentence: 'Must be a permanent resident.' },
        { kind: 'work_permission', timing: 'current', quotedSentence: 'Must have work permission.' },
        { kind: 'no_sponsorship_now_or_future', timing: 'current' },
      ],
    })
  })

  it('removes one work-rights condition with the remaining quote intact', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: job({ workRightsRestrictions: conditions }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove Current work permission' }))

    await waitFor(() => expect(patchBodies(api)).toHaveLength(1))
    expect(patchBodies(api)[0]).toEqual({
      workRightsRestrictions: [
        { kind: 'permanent_residency', timing: 'current', quotedSentence: 'Must be a permanent resident.' },
      ],
    })
  })
})

describe('JobDetailPage freshness', () => {
  it('shows a correction made in another tab when the tab becomes visible again', async () => {
    const api = installMockApi()
    let title = 'Original title'
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ title }) }))

    renderJob()
    expect(await screen.findByRole('heading', { level: 1, name: 'Original title' })).toBeInTheDocument()

    title = 'Corrected elsewhere'
    document.dispatchEvent(new Event('visibilitychange', { bubbles: true }))

    expect(await screen.findByRole('heading', { level: 1, name: 'Corrected elsewhere' })).toBeInTheDocument()
  })
})

describe('JobDetailPage removal', () => {
  const unsafeRequests = (api: ReturnType<typeof installMockApi>) =>
    api.requests.filter((r) => r.method !== 'GET')

  it('explains the consequence and sends nothing when the removal is cancelled', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove job…' }))

    const dialog = await screen.findByRole('dialog', { name: 'Remove this job?' })
    expect(within(dialog).getByText(/cannot be undone/)).toBeInTheDocument()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog', { name: 'Remove this job?' })).not.toBeInTheDocument()

    fireEvent.click(await screen.findByRole('button', { name: 'Remove job…' }))
    const again = await screen.findByRole('dialog', { name: 'Remove this job?' })
    fireEvent(again, new Event('cancel', { cancelable: true }))
    expect(screen.queryByRole('dialog', { name: 'Remove this job?' })).not.toBeInTheDocument()

    expect(unsafeRequests(api)).toHaveLength(0)
  })

  it('returns focus to the Remove button when the removal is cancelled', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', '/applications', () => ({ body: [] }))

    renderJob()
    const opener = await screen.findByRole('button', { name: 'Remove job…' })
    opener.focus()
    fireEvent.click(opener)
    const dialog = await screen.findByRole('dialog', { name: 'Remove this job?' })
    // A browser's showModal moves focus into the dialog; the test polyfill does not, so do it here.
    const cancel = within(dialog).getByRole('button', { name: 'Cancel' })
    cancel.focus()
    fireEvent.click(cancel)

    expect(screen.getByRole('button', { name: 'Remove job…' })).toHaveFocus()
  })
})

describe('JobDetailPage confirmed removal', () => {
  it('asks for a confirmation from the browser session, then deletes with the same action id', async () => {
    const api = installMockApi()
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    api.on('DELETE', `/jobs/${JOB_ID}`, () => ({ status: 204 }))

    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove job…' }))
    const dialog = await screen.findByRole('dialog', { name: 'Remove this job?' })

    expect(api.requests.filter((r) => ['POST', 'DELETE'].includes(r.method))).toHaveLength(0)

    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove job' }))

    await waitFor(() => expect(api.requests.some((r) => r.method === 'DELETE')).toBe(true))
    const session = api.requests.find((r) => r.path === '/confirmations/session')
    expect(session?.headers.get('X-Nextora-Interaction')).toBe('browser')

    const confirmation = api.requests.find((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(confirmation?.headers.get('X-CSRF-Token')).toBe('csrf-1')
    expect(confirmation?.body).toMatchObject({ purpose: 'job_remove', resourceId: JOB_ID, intent: {} })
    const actionId = (confirmation?.body as { actionId: string }).actionId

    const deletion = api.requests.find((r) => r.method === 'DELETE')
    expect(deletion?.headers.get('X-Action-Id')).toBe(actionId)
    expect(deletion?.headers.get('X-Confirmation-Token')).toBe('tok-1')
  })
})

describe('JobDetailPage removal failures', () => {
  const problemBody = (code: string, status: number) => ({
    status,
    body: { type: 'about:blank', title: code, status, code },
  })
  const openConfirmed = async (api: ReturnType<typeof installMockApi>) => {
    api.on('GET', `/jobs/${JOB_ID}`, () => ({ body: job({ rawText: 'Line' }) }))
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    renderJob()
    fireEvent.click(await screen.findByRole('button', { name: 'Remove job…' }))
    return screen.findByRole('dialog', { name: 'Remove this job?' })
  }

  it('explains why a Job with applications is kept and keeps the dialog for a later decision', async () => {
    const api = installMockApi()
    const dialog = await openConfirmed(api)
    api.on('DELETE', `/jobs/${JOB_ID}`, () => problemBody('JOB_HAS_APPLICATIONS', 409))

    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove job' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This job has applications, so it cannot be removed while any of them refers to it.',
    )
    expect(screen.getByRole('dialog', { name: 'Remove this job?' })).toBeInTheDocument()
  })

  it('treats an already-removed Job as gone and leaves the page', async () => {
    const api = installMockApi()
    const dialog = await openConfirmed(api)
    api.on('DELETE', `/jobs/${JOB_ID}`, () => problemBody('NOT_FOUND', 404))

    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove job' }))

    await waitFor(() =>
      expect(screen.queryByRole('dialog', { name: 'Remove this job?' })).not.toBeInTheDocument(),
    )
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('asks again when the confirmation was refused, using a new action id for the retry', async () => {
    const api = installMockApi()
    const dialog = await openConfirmed(api)
    let deletes = 0
    api.on('DELETE', `/jobs/${JOB_ID}`, () => {
      deletes += 1
      return deletes === 1 ? problemBody('CONFIRMATION_REQUIRED', 409) : { status: 204 }
    })

    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove job' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The confirmation was not accepted or has expired. Try again.')

    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove job' }))
    await waitFor(() => expect(deletes).toBe(2))

    const actionIds = api.requests
      .filter((r) => r.method === 'DELETE')
      .map((r) => r.headers.get('X-Action-Id'))
    expect(actionIds).toHaveLength(2)
    expect(actionIds[0]).not.toBe(actionIds[1])
  })
})
