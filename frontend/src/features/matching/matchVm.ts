import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'

type MatchView = components['schemas']['MatchView']
type EligibilityCheck = components['schemas']['EligibilityCheck']
type PreferenceComparison = components['schemas']['PreferenceComparison']
type Job = components['schemas']['Job']

export type EligibilityState = 'pass' | 'conflict' | 'unknown'

export type JobSays =
  | { kind: 'quote'; text: string }
  | { kind: 'proposal'; text: string; quoteStatus: string; reviewId: string }
  | { kind: 'condition'; condition: ConditionSummary }
  | { kind: 'notStated' }

export type WorkRightsKind = 'permanent_residency' | 'work_permission' | 'sponsorship_to_start' | 'no_sponsorship_now_or_future'

// A stated Job condition without a quote, described from its saved fields only. Never from the original text.
export type ConditionSummary =
  | { family: 'language'; language: string; level?: LanguageLevel }
  | { family: 'experience'; maxMonths: number }
  | { family: 'graduationRelative'; months: number }
  | { family: 'graduationCohort'; year: number }
  | { family: 'graduationRange'; from?: string; to?: string }
  | { family: 'workRights'; kind: WorkRightsKind }
  | { family: 'other' }

export type ProfileSays =
  | { kind: 'workPermission'; value: string }
  | { kind: 'boolean'; value: boolean }
  | { kind: 'languageLevel'; level: LanguageLevel }
  | { kind: 'months'; months: number }
  | { kind: 'graduation'; degreeLevel: DegreeLevel; status: 'completed' | 'expected'; year: number; month: number; day?: number }
  | { kind: 'none' }

export type DegreeLevel = 'associate' | 'bachelor' | 'master' | 'doctorate'
const DEGREE_LEVELS = new Set<string>(['associate', 'bachelor', 'master', 'doctorate'])

// A degree the server used for a graduation check. Any field it cannot read makes the whole value unreadable.
function graduationOf(value: unknown): ProfileSays | null {
  if (typeof value !== 'object' || value === null) {
    return null
  }
  const { degreeLevel, status, year, month, day } = value as Record<string, unknown>
  if (typeof degreeLevel !== 'string' || !DEGREE_LEVELS.has(degreeLevel)) {
    return null
  }
  if (status !== 'completed' && status !== 'expected') {
    return null
  }
  if (!Number.isInteger(year) || !Number.isInteger(month) || (month as number) < 1 || (month as number) > 12) {
    return null
  }
  if (day != null && (!Number.isInteger(day) || (day as number) < 1 || (day as number) > 31)) {
    return null
  }
  return {
    kind: 'graduation',
    degreeLevel: degreeLevel as DegreeLevel,
    status,
    year: year as number,
    month: month as number,
    ...(day != null ? { day: day as number } : {}),
  }
}

export type LanguageLevel = 'none' | 'basic' | 'conversational' | 'proficient' | 'fluent'
const LANGUAGE_LEVELS = new Set<string>(['none', 'basic', 'conversational', 'proficient', 'fluent'])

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
  // What the row is about within its dimension, as the Job wrote it (for example the language).
  subject?: string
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
  if (check.profileField === 'languages' && typeof value === 'object' && value !== null) {
    const level = (value as { level?: unknown }).level
    if (typeof level === 'string' && LANGUAGE_LEVELS.has(level)) {
      return { kind: 'languageLevel', level: level as LanguageLevel }
    }
  }
  if (check.profileField === 'fullTimeExperienceMonths' && Number.isInteger(value) && (value as number) >= 0) {
    return { kind: 'months', months: value as number }
  }
  if (check.profileField === 'graduationDates') {
    return graduationOf(value) ?? { kind: 'none' }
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
// Each key is written out in full so the catalog check can see it is used.
const REASON_IDS = {
  ELIGIBILITY_MET: 'match.reason.ELIGIBILITY_MET',
  JOB_CONDITION_NOT_STATED: 'match.reason.JOB_CONDITION_NOT_STATED',
  PROFILE_FACT_MISSING: 'match.reason.PROFILE_FACT_MISSING',
  UNSUPPORTED_CONDITION: 'match.reason.UNSUPPORTED_CONDITION',
  UNSUPPORTED_CONDITION_TIMING: 'match.reason.UNSUPPORTED_CONDITION_TIMING',
  JOB_CONDITION_INCOMPLETE: 'match.reason.JOB_CONDITION_INCOMPLETE',
  PERMANENT_RESIDENCY_REQUIRED: 'match.reason.PERMANENT_RESIDENCY_REQUIRED',
  WORK_PERMISSION_REQUIRED: 'match.reason.WORK_PERMISSION_REQUIRED',
  SPONSORSHIP_TO_START_REQUIRED: 'match.reason.SPONSORSHIP_TO_START_REQUIRED',
  RESTRICTED_WORK_PERMISSION_UNESTABLISHED: 'match.reason.RESTRICTED_WORK_PERMISSION_UNESTABLISHED',
  FUTURE_SPONSORSHIP_NOT_ASSESSED: 'match.reason.FUTURE_SPONSORSHIP_NOT_ASSESSED',
  LANGUAGE_LEVEL_BELOW_REQUIRED: 'match.reason.LANGUAGE_LEVEL_BELOW_REQUIRED',
  LANGUAGE_LEVEL_UNSPECIFIED: 'match.reason.LANGUAGE_LEVEL_UNSPECIFIED',
  AMBIGUOUS_LANGUAGE: 'match.reason.AMBIGUOUS_LANGUAGE',
  INCOMPARABLE_LANGUAGE_MODALITY: 'match.reason.INCOMPARABLE_LANGUAGE_MODALITY',
  GRADUATION_OUTSIDE_WINDOW: 'match.reason.GRADUATION_OUTSIDE_WINDOW',
  GRADUATION_PRECISION_STRADDLES_CUTOFF: 'match.reason.GRADUATION_PRECISION_STRADDLES_CUTOFF',
  GRADUATION_PRECISION_AMBIGUOUS_ORDERING: 'match.reason.GRADUATION_PRECISION_AMBIGUOUS_ORDERING',
  GRADUATION_REFERENCE_UNRESOLVED: 'match.reason.GRADUATION_REFERENCE_UNRESOLVED',
  COMPLETED_GRADUATION_REQUIRED: 'match.reason.COMPLETED_GRADUATION_REQUIRED',
  EXPERIENCE_EXCEEDS_CAP: 'match.reason.EXPERIENCE_EXCEEDS_CAP',
  INCOMPARABLE_EXPERIENCE_SCOPE: 'match.reason.INCOMPARABLE_EXPERIENCE_SCOPE',
  QUOTE_NOT_VERBATIM: 'match.reason.QUOTE_NOT_VERBATIM',
  OPTIONAL_OR_INVITATION_CLAUSE: 'match.reason.OPTIONAL_OR_INVITATION_CLAUSE',
  QUOTE_CONTRADICTS_CONDITION: 'match.reason.QUOTE_CONTRADICTS_CONDITION',
  QUOTE_MISMATCHES_CONDITION: 'match.reason.QUOTE_MISMATCHES_CONDITION',
  UNSUPPORTED_EXTRACTED_WINDOW: 'match.reason.UNSUPPORTED_EXTRACTED_WINDOW',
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

// The language a row is about, exactly as the Job's condition states it. Only language rows have one.
function subjectOf(check: EligibilityCheck, job: Job): string | undefined {
  if (check.dimension !== 'language' || !check.conditionId) {
    return undefined
  }
  const language = job.languageRequirements?.find((item) => item.id === check.conditionId)?.language
  return language?.trim() ? language : undefined
}

const WORK_RIGHTS_KINDS = new Set<string>([
  'permanent_residency',
  'work_permission',
  'sponsorship_to_start',
  'no_sponsorship_now_or_future',
])

const isWholeNumber = (value: unknown): value is number => Number.isInteger(value) && (value as number) >= 0

function summaryOf(check: EligibilityCheck, job: Job, id: string): ConditionSummary {
  switch (check.dimension) {
    case 'language': {
      const cond = job.languageRequirements?.find((item) => item.id === id)
      if (!cond?.language?.trim()) {
        return { family: 'other' }
      }
      const level = cond.level && LANGUAGE_LEVELS.has(cond.level) ? (cond.level as LanguageLevel) : undefined
      return { family: 'language', language: cond.language, ...(level ? { level } : {}) }
    }
    case 'experience_cap': {
      const cond = job.experienceCaps?.find((item) => item.id === id)
      return isWholeNumber(cond?.maxMonths) ? { family: 'experience', maxMonths: cond.maxMonths } : { family: 'other' }
    }
    case 'graduation': {
      const cond = job.graduationConditions?.find((item) => item.id === id)
      if (cond?.windowKind === 'relative' && isWholeNumber(cond.relativeMonths)) {
        return { family: 'graduationRelative', months: cond.relativeMonths }
      }
      if (cond?.windowKind === 'cohort' && isWholeNumber(cond.cohortYear)) {
        return { family: 'graduationCohort', year: cond.cohortYear }
      }
      if (cond?.windowKind === 'date_range' && (cond.dateFrom || cond.dateTo)) {
        return {
          family: 'graduationRange',
          ...(cond.dateFrom ? { from: cond.dateFrom } : {}),
          ...(cond.dateTo ? { to: cond.dateTo } : {}),
        }
      }
      return { family: 'other' }
    }
    case 'work_rights': {
      const kind = job.workRightsRestrictions?.find((item) => item.id === id)?.kind
      return kind && WORK_RIGHTS_KINDS.has(kind) ? { family: 'workRights', kind: kind as WorkRightsKind } : { family: 'other' }
    }
    default:
      return { family: 'other' }
  }
}

function jobSaysOf(check: EligibilityCheck, job: Job): JobSays {
  if (check.conditionId) {
    const cond = conditionListOf(check, job)?.find((item) => item.id === check.conditionId)
    if (cond?.quotedSentence) {
      return { kind: 'quote', text: cond.quotedSentence }
    }
    // The condition exists but was entered without a quote: describe it, never call it not stated.
    if (cond) {
      return { kind: 'condition', condition: summaryOf(check, job, cond.id) }
    }
    const review = (job.reviews ?? []).find((item) => item.itemId === check.conditionId)
    if (review) {
      const proposal = review.proposal as { text?: unknown } | null | undefined
      const text = review.quote ?? (typeof proposal?.text === 'string' ? proposal.text : '')
      return { kind: 'proposal', text, quoteStatus: review.quoteStatus, reviewId: review.itemId ?? check.conditionId }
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
      subject: subjectOf(check, job),
      state: stateOf(check.status),
      reasonId: reasonIdOf(check.reasonCode),
      jobSays: jobSaysOf(check, job),
      profileSays: profileSaysOf(check),
      reference: referenceOf(check),
      answer: answerOf(check),
    })),
  }
}
