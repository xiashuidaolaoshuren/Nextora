import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { toMatchVm } from './matchVm'

type MatchView = components['schemas']['MatchView']
type Job = components['schemas']['Job']

const jobId = '11111111-1111-4111-8111-111111111111'
const conditionId = '22222222-2222-4222-8222-222222222222'

const job = {
  id: jobId,
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
  rawText: 'Fluent English required.',
  workRightsRestrictions: [
    {
      id: conditionId,
      origin: 'extracted',
      kind: 'work_permission',
      timing: 'current',
      quotedSentence: 'Fluent English required.',
    },
  ],
} as unknown as Job

const match = {
  jobId,
  rulesVersion: 'v1',
  assessedAt: '2026-11-20T08:00:00Z',
  assessmentDate: '2026-11-20',
  eligibility: [
    {
      dimension: 'work_rights',
      status: 'fail',
      reasonCode: 'WORK_PERMISSION_REQUIRED',
      profileField: 'workPermission',
      conditionId,
      sourceOrigin: 'extracted',
      quoteStatus: 'verified',
      jobValue: 'work_permission',
      profileValue: 'no',
    },
    {
      dimension: 'language',
      status: 'unknown',
      reasonCode: 'JOB_CONDITION_NOT_STATED',
    },
  ],
  preferences: [],
} as unknown as MatchView

describe('toMatchVm preferences', () => {
  const prefs = (rows: Array<{ dimension: string; status: string; reasonCode: string }>) =>
    ({ ...match, eligibility: [], preferences: rows }) as unknown as MatchView

  it('maps a preference result to match or mismatch, never pass or conflict', () => {
    const vm = toMatchVm(
      prefs([
        { dimension: 'district', status: 'match', reasonCode: 'PREFERENCE_MATCH' },
        { dimension: 'work_mode', status: 'mismatch', reasonCode: 'PREFERENCE_MISMATCH' },
      ]),
      job,
    )
    expect(vm.preferences.map((row) => row.state)).toEqual(['match', 'mismatch'])
  })

  it('keeps an incomparable preference as unknown with its reason', () => {
    const [row] = toMatchVm(
      prefs([{ dimension: 'salary', status: 'unknown', reasonCode: 'SALARY_RANGE_STRADDLES_FLOOR' }]),
      job,
    ).preferences
    expect(row.state).toBe('unknown')
    expect(row.dimension).toBe('salary')
  })
})

describe('toMatchVm in-place answers', () => {
  const missing = (profileField: string, dimension = 'work_rights') =>
    ({
      ...match,
      eligibility: [{ dimension, status: 'unknown', reasonCode: 'PROFILE_FACT_MISSING', profileField }],
    }) as unknown as MatchView

  it('offers the residency question for a missing residency fact', () => {
    expect(toMatchVm(missing('hongKongPermanentResident'), job).eligibility[0].answer).toEqual({ kind: 'residency' })
  })

  it('offers the can-work and visa questions for their facts', () => {
    expect(toMatchVm(missing('workPermission'), job).eligibility[0].answer).toEqual({ kind: 'canWork' })
    expect(toMatchVm(missing('sponsorshipToStart'), job).eligibility[0].answer).toEqual({ kind: 'needsVisa' })
  })

  it('offers a language answer for a missing fixed language, with its name from the Job', () => {
    const lang = {
      ...match,
      eligibility: [
        {
          dimension: 'language',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'languages',
          jobValue: { language: 'english', level: 'fluent' },
        },
      ],
    } as unknown as MatchView
    expect(toMatchVm(lang, job).eligibility[0].answer).toEqual({ kind: 'language', language: 'English' })
  })

  it('offers no language answer for a language outside the three fixed ones', () => {
    const other = {
      ...match,
      eligibility: [
        {
          dimension: 'language',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'languages',
          jobValue: { language: 'japanese', level: 'basic' },
        },
      ],
    } as unknown as MatchView
    expect(toMatchVm(other, job).eligibility[0].answer).toBeNull()
  })

  it('offers the experience answer for a missing experience total', () => {
    expect(
      toMatchVm(missing('fullTimeExperienceMonths', 'experience_cap'), job).eligibility[0].answer,
    ).toEqual({ kind: 'experience' })
  })

  it('links to the degree section for a missing graduation date', () => {
    expect(toMatchVm(missing('graduationDates', 'graduation'), job).eligibility[0].answer).toEqual({
      kind: 'degreesLink',
    })
  })

  it('offers no answer for an unknown caused by something other than a missing fact', () => {
    const [row] = toMatchVm(match, job).eligibility
    expect(row.answer).toBeNull()
  })
})

describe('toMatchVm graduation reference', () => {
  const graduation = (extra: Record<string, unknown>) =>
    ({
      ...match,
      eligibility: [{ dimension: 'graduation', status: 'pass', reasonCode: 'ELIGIBILITY_MET', ...extra }],
    }) as unknown as MatchView

  it('names the assessment date when the Job gave no reference', () => {
    const [row] = toMatchVm(graduation({ basis: 'assessment_date', referenceDate: '2026-11-20' }), job).eligibility
    expect(row.reference).toEqual({ kind: 'assessmentDate', date: '2026-11-20' })
  })

  it('names the Job date when the Job stated one', () => {
    const [row] = toMatchVm(graduation({ basis: 'job_date', referenceDate: '2026-12-01' }), job).eligibility
    expect(row.reference).toEqual({ kind: 'jobDate', date: '2026-12-01' })
  })

  it('names the Job deadline when the server resolved the Job event to a date', () => {
    const [row] = toMatchVm(
      graduation({ basis: 'job_event', referenceDate: '2026-12-15', referenceEvent: 'application_deadline' }),
      job,
    ).eligibility
    expect(row.reference).toEqual({ kind: 'jobEvent', date: '2026-12-15' })
  })

  it('keeps an unresolved event visible and gives no date', () => {
    const [row] = toMatchVm(
      graduation({ status: 'unknown', basis: 'unresolved_event', referenceEvent: 'Campus recruitment day' }),
      job,
    ).eligibility
    expect(row.reference).toEqual({ kind: 'unresolvedEvent', event: 'Campus recruitment day' })
  })

  it('has no reference for a non-graduation row', () => {
    const [row] = toMatchVm(match, job).eligibility
    expect(row.reference).toBeNull()
  })
})

describe('toMatchVm profile values', () => {
  it('narrows a work-permission answer to its code', () => {
    const [row] = toMatchVm(match, job).eligibility
    expect(row.profileSays).toEqual({ kind: 'workPermission', value: 'no' })
  })

  it('treats a profile value of an unrecognised shape as not covered', () => {
    const odd = {
      ...match,
      eligibility: [{ dimension: 'work_rights', status: 'unknown', reasonCode: 'PROFILE_FACT_MISSING', profileField: 'unknownField', profileValue: { weird: true } }],
    } as unknown as MatchView
    expect(toMatchVm(odd, job).eligibility[0].profileSays).toEqual({ kind: 'none' })
  })
})

describe('toMatchVm row identity', () => {
  it('gives repeated dimensions distinct keys by condition', () => {
    const two = {
      ...match,
      eligibility: [
        { dimension: 'work_rights', status: 'fail', reasonCode: 'PERMANENT_RESIDENCY_REQUIRED', conditionId },
        {
          dimension: 'work_rights',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'workPermission',
        },
      ],
    } as unknown as MatchView
    expect(toMatchVm(two, job).eligibility.map((row) => row.key)).toEqual([
      `work_rights:${conditionId}`,
      'work_rights:not-stated',
    ])
  })
})

describe('toMatchVm Job quotes', () => {
  it('shows the quote from a language condition', () => {
    const languageId = '44444444-4444-4444-8444-444444444444'
    const langJob = {
      ...job,
      languageRequirements: [
        {
          id: languageId,
          origin: 'extracted',
          language: 'English',
          level: 'fluent',
          quotedSentence: 'Fluent English required.',
        },
      ],
    } as unknown as Job
    const lang = {
      ...match,
      eligibility: [
        {
          dimension: 'language',
          status: 'unknown',
          reasonCode: 'PROFILE_FACT_MISSING',
          profileField: 'languages',
          conditionId: languageId,
          jobValue: { language: 'english', level: 'fluent' },
        },
      ],
    } as unknown as MatchView
    expect(toMatchVm(lang, langJob).eligibility[0].jobSays).toEqual({
      kind: 'quote',
      text: 'Fluent English required.',
    })
  })

  it('does not borrow another condition quote when the ID is unmatched', () => {
    const stale = {
      ...match,
      eligibility: [
        {
          dimension: 'work_rights',
          status: 'fail',
          reasonCode: 'PERMANENT_RESIDENCY_REQUIRED',
          conditionId: '33333333-3333-4333-8333-333333333333',
        },
      ],
    } as unknown as MatchView
    expect(toMatchVm(stale, job).eligibility[0].jobSays).toEqual({ kind: 'notStated' })
  })
})

describe('toMatchVm eligibility rows', () => {
  it('maps a wire fail to the conflict state with a cataloged reason', () => {
    const [row] = toMatchVm(match, job).eligibility
    expect(row.dimension).toBe('work_rights')
    expect(row.state).toBe('conflict')
    expect(row.reasonId).toBe('match.reason.WORK_PERMISSION_REQUIRED')
  })

  it('shows the verified quote as the Job condition for a stated condition', () => {
    const [row] = toMatchVm(match, job).eligibility
    expect(row.jobSays).toEqual({ kind: 'quote', text: 'Fluent English required.' })
  })

  it('marks a missing Job condition as not stated and keeps the row unknown', () => {
    const row = toMatchVm(match, job).eligibility[1]
    expect(row.state).toBe('unknown')
    expect(row.jobSays).toEqual({ kind: 'notStated' })
  })
})
