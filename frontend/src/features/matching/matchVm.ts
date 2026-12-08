import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'

type MatchView = components['schemas']['MatchView']
type EligibilityCheck = components['schemas']['EligibilityCheck']
type PreferenceComparison = components['schemas']['PreferenceComparison']
type Job = components['schemas']['Job']

export type EligibilityState = 'pass' | 'conflict' | 'unknown'

export type JobSays = { kind: 'quote'; text: string } | { kind: 'notStated' }

export type ProfileSays =
  | { kind: 'workPermission'; value: string }
  | { kind: 'boolean'; value: boolean }
  | { kind: 'none' }

export type ReferenceVm =
  | { kind: 'assessmentDate'; date: string }
  | { kind: 'jobDate'; date: string }
  | { kind: 'jobEvent'; date: string }
  | { kind: 'unresolvedEvent'; event: string }

// The in-place control that answers the missing Profile fact behind an Unknown. Null when none applies.
export type AnswerVm =
  | { kind: 'residency' }
  | { kind: 'canWork' }
  | { kind: 'needsVisa' }
  | { kind: 'experience' }
  | { kind: 'degreesLink' }
  | { kind: 'language'; language: FixedLanguage }

// The three languages the Profile stores by name. Other languages are explained but not answered here.
export type FixedLanguage = 'Cantonese' | 'English' | 'Mandarin'
const FIXED_LANGUAGE_BY_CANONICAL: Record<string, FixedLanguage> = {
  cantonese: 'Cantonese',
  english: 'English',
  mandarin: 'Mandarin',
}

export interface EligibilityRowVm {
  // Stable identity: one Job condition, or the dimension's "not stated" placeholder.
  key: string
  dimension: EligibilityCheck['dimension']
  state: EligibilityState
  reasonId: MessageId
  jobSays: JobSays
  profileSays: ProfileSays
  reference: ReferenceVm | null
  answer: AnswerVm | null
}

const ANSWER_BY_FIELD: Record<string, AnswerVm> = {
  hongKongPermanentResident: { kind: 'residency' },
  workPermission: { kind: 'canWork' },
  sponsorshipToStart: { kind: 'needsVisa' },
  fullTimeExperienceMonths: { kind: 'experience' },
  graduationDates: { kind: 'degreesLink' },
}

// Only a missing Profile fact can be answered here. Restrictions, future sponsorship and other reasons only explain.
function answerOf(check: EligibilityCheck): AnswerVm | null {
  if (check.reasonCode !== 'PROFILE_FACT_MISSING' || !check.profileField) {
    return null
  }
  if (check.profileField === 'languages') {
    const value: unknown = check.jobValue
    const language = typeof value === 'object' && value !== null ? (value as { language?: unknown }).language : undefined
    const fixed = typeof language === 'string' ? FIXED_LANGUAGE_BY_CANONICAL[language] : undefined
    return fixed ? { kind: 'language', language: fixed } : null
  }
  return Object.hasOwn(ANSWER_BY_FIELD, check.profileField) ? ANSWER_BY_FIELD[check.profileField] : null
}

// Shows the date a graduation check used and where it came from. Only the server decides the basis.
function referenceOf(check: EligibilityCheck): ReferenceVm | null {
  if (check.dimension !== 'graduation') {
    return null
  }
  if (check.basis === 'unresolved_event' && check.referenceEvent) {
    return { kind: 'unresolvedEvent', event: check.referenceEvent }
  }
  if (check.basis === 'job_date' && check.referenceDate) {
    return { kind: 'jobDate', date: check.referenceDate }
  }
  if (check.basis === 'job_event' && check.referenceDate) {
    return { kind: 'jobEvent', date: check.referenceDate }
  }
  if (check.basis === 'assessment_date' && check.referenceDate) {
    return { kind: 'assessmentDate', date: check.referenceDate }
  }
  return null
}

const WORK_PERMISSION_VALUES = new Set(['yes', 'no', 'yes_with_restrictions'])

// Narrows the wire profile value per field. An unrecognised shape is treated as not covered, never guessed.
function profileSaysOf(check: EligibilityCheck): ProfileSays {
  const value: unknown = check.profileValue
  if (check.profileField === 'workPermission' && typeof value === 'string' && WORK_PERMISSION_VALUES.has(value)) {
    return { kind: 'workPermission', value }
  }
  if (
    (check.profileField === 'hongKongPermanentResident' || check.profileField === 'sponsorshipToStart') &&
    typeof value === 'boolean'
  ) {
    return { kind: 'boolean', value }
  }
  return { kind: 'none' }
}

export type PreferenceState = 'match' | 'mismatch' | 'unknown'

export interface PreferenceRowVm {
  dimension: PreferenceComparison['dimension']
  state: PreferenceState
  reasonId: MessageId
}

export interface MatchVm {
  assessmentDate: string
  eligibility: EligibilityRowVm[]
  preferences: PreferenceRowVm[]
}

// Preferences are informational. They use their own states and never reuse the pass/conflict vocabulary.
function preferenceStateOf(status: string): PreferenceState {
  if (status === 'match' || status === 'mismatch') {
    return status
  }
  return 'unknown'
}

// Reason codes the UI has copy for. Anything else falls back to the generic message.
const REASON_IDS = {
  WORK_PERMISSION_REQUIRED: 'match.reason.WORK_PERMISSION_REQUIRED',
} as const satisfies Record<string, MessageId>

function reasonIdOf(code: string): MessageId {
  return Object.hasOwn(REASON_IDS, code)
    ? REASON_IDS[code as keyof typeof REASON_IDS]
    : 'match.reason.unrecognized'
}

function stateOf(status: string): EligibilityState {
  if (status === 'pass') {
    return 'pass'
  }
  return status === 'fail' ? 'conflict' : 'unknown'
}

type QuotedCondition = { id: string; quotedSentence?: string | null }

// Only the family named by the row is searched, so an unmatched ID never borrows another condition's quote.
function conditionListOf(check: EligibilityCheck, job: Job): QuotedCondition[] | undefined {
  switch (check.dimension) {
    case 'work_rights':
      return job.workRightsRestrictions
    case 'language':
      return job.languageRequirements
    case 'graduation':
      return job.graduationConditions
    case 'experience_cap':
      return job.experienceCaps
    default:
      return undefined
  }
}

function jobSaysOf(check: EligibilityCheck, job: Job): JobSays {
  if (check.conditionId) {
    const quote = conditionListOf(check, job)?.find((item) => item.id === check.conditionId)?.quotedSentence
    if (quote) {
      return { kind: 'quote', text: quote }
    }
  }
  return { kind: 'notStated' }
}

// The only place wire data enters the match view. Components receive MatchVm and never evaluate rules.
export function toMatchVm(match: MatchView, job: Job): MatchVm {
  return {
    assessmentDate: match.assessmentDate,
    preferences: match.preferences.map((row) => ({
      dimension: row.dimension,
      state: preferenceStateOf(row.status),
      reasonId: 'match.reason.unrecognized',
    })),
    eligibility: match.eligibility.map((check) => ({
      key: check.conditionId ? `${check.dimension}:${check.conditionId}` : `${check.dimension}:not-stated`,
      dimension: check.dimension,
      state: stateOf(check.status),
      reasonId: reasonIdOf(check.reasonCode),
      jobSays: jobSaysOf(check, job),
      profileSays: profileSaysOf(check),
      reference: referenceOf(check),
      answer: answerOf(check),
    })),
  }
}
