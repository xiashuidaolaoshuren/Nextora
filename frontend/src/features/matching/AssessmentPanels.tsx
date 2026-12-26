import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { useQueryClient } from '@tanstack/react-query'
import { type IntlShape, useIntl } from 'react-intl'
import { formatDate } from '../common/dates'
import { useJobPatch } from '../jobs/useJobPatch'
import { UseSuggestionButton } from '../jobs/UseSuggestionButton'
import { invalidateAssessments } from './assessmentQueries'
import { FitPanel } from './FitPanel'
import { InPlaceAnswer } from './InPlaceAnswer'
import {
  type ConditionSummary,
  type DegreeLevel,
  type EligibilityRowVm,
  type LanguageLevel,
  type MatchVm,
  type PreferenceRowVm,
  type ReferenceVm,
  type WorkRightsKind,
  toMatchVm,
} from './matchVm'
import { useHongKongRollover } from './useHongKongRollover'
import { useMatch } from './useMatch'

type Job = components['schemas']['Job']

const STATE_IDS = {
  pass: { id: 'match.state.pass', tag: 'st-pass' },
  conflict: { id: 'match.state.conflict', tag: 'st-conflict' },
  unknown: { id: 'match.state.unknown', tag: 'st-unknown' },
} as const satisfies Record<string, { id: MessageId; tag: string }>

const PREFERENCE_IDS = {
  match: 'match.preference.match',
  mismatch: 'match.preference.mismatch',
  unknown: 'match.preference.unknown',
} as const satisfies Record<string, MessageId>

const DIMENSION_IDS = {
  work_rights: 'match.dimension.work_rights',
  language: 'match.dimension.language',
  graduation: 'match.dimension.graduation',
  experience_cap: 'match.dimension.experience_cap',
  district: 'match.dimension.district',
  work_mode: 'match.dimension.work_mode',
  salary: 'match.dimension.salary',
  employment_type: 'match.dimension.employment_type',
  desired_level: 'match.dimension.desired_level',
} as const satisfies Record<string, MessageId>

// Mounted on the Job page. Its own loading and error states leave the rest of the page usable.
export function AssessmentPanels({ job }: { job: Job }) {
  const t = useT()
  const queryClient = useQueryClient()
  const match = useMatch(job.id)
  // A visible result is refetched when the Hong Kong date moves on, without any provider action.
  useHongKongRollover(match.data?.assessmentDate, () => {
    void invalidateAssessments(queryClient)
  })

  if (match.isPending) {
    return (
      <section className="card match-section" aria-busy="true" aria-label={t('match.eligibility.title')}>
        <p className="muted">{t('match.loading')}</p>
      </section>
    )
  }
  if (match.isError || !match.data) {
    return (
      <section className="card match-section">
        <div className="card-body">
          <p className="field-error">{t('match.error.title')}</p>
          <button type="button" className="btn" onClick={() => match.refetch()}>
            {t('match.retry')}
          </button>
        </div>
      </section>
    )
  }

  const vm: MatchVm = toMatchVm(match.data, job)
  return (
    <>
      <section className="card match-section" aria-label={t('match.eligibility.title')}>
        <div className="card-head">
          <h3>{t('match.eligibility.title')}</h3>
          <p className="advisory">{t('match.advisory')}</p>
        </div>
        <ul className="elig-list">
          {vm.eligibility.map((row) => (
            <EligibilityItem key={row.key} row={row} jobId={job.id} />
          ))}
        </ul>
      </section>
      <section className="card match-section prefs-card" aria-label={t('match.preferences.title')}>
        <div className="card-head">
          <h3>{t('match.preferences.title')}</h3>
          <p className="muted small">{t('match.preferences.note')}</p>
        </div>
        <ul className="pref-chips">
          {vm.preferences.map((row) => (
            <PreferenceItem key={row.dimension} row={row} />
          ))}
        </ul>
      </section>
      <FitPanel job={job} fit={match.data.fit} />
    </>
  )
}

function EligibilityItem({ row, jobId }: { row: EligibilityRowVm; jobId: string }) {
  const t = useT()
  const intl = useIntl()
  const patch = useJobPatch(jobId)
  const state = STATE_IDS[row.state]
  const proposal = row.jobSays.kind === 'proposal' ? row.jobSays : null
  const jobSays =
    row.jobSays.kind === 'quote'
      ? `“${row.jobSays.text}”`
      : row.jobSays.kind === 'condition'
        ? conditionTextOf(row.jobSays.condition, t, intl)
        : row.jobSays.kind === 'proposal'
          ? null
          : t('match.jobSays.notStated')
  return (
    <li className="elig-item">
      <div className="elig-top">
        <span className={`tag ${state.tag}`}>{t(state.id)}</span>
        <h4>
          {row.dimension === 'language' && row.subject
            ? t('match.dimension.languageNamed', { language: row.subject })
            : t(DIMENSION_IDS[row.dimension])}
        </h4>
        <span className="muted small">{t(row.reasonId)}</span>
      </div>
      <div className="elig-grid">
        <div>
          <span className="mini-label">{t('match.jobSays.label')}</span>
          {proposal ? (
            <span className="profile-val od-cluster">
              <span>{t('match.jobSays.proposal')}</span>
              <span>
                {t(
                  proposal.quoteStatus === 'verified'
                    ? 'match.jobSays.proposalVerified'
                    : 'match.jobSays.proposalUnverified',
                )}
              </span>
              {proposal.text ? <span>{t('job.review.quoted', { quote: proposal.text })}</span> : null}
              <UseSuggestionButton reviewId={proposal.reviewId} text={proposal.text} />
              <button
                type="button"
                className="btn btn-sm btn-ghost"
                disabled={patch.isPending}
                aria-label={t('job.review.dismissAria', { text: proposal.text })}
                onClick={() => patch.mutate({ dismissReviewIds: [proposal.reviewId] })}
              >
                {t('job.review.dismiss')}
              </button>
            </span>
          ) : (
            <span className="profile-val">{jobSays}</span>
          )}
        </div>
        <div>
          <span className="mini-label">{t('match.profileSays.label')}</span>
          <span className="profile-val">{profileTextOf(row, t, intl)}</span>
        </div>
      </div>
      {row.state === 'unknown' ? <p className="muted small">{t('match.unknown.guess')}</p> : null}
      {row.reference ? <ReferenceLine reference={row.reference} /> : null}
      {row.answer ? <InPlaceAnswer answer={row.answer} /> : null}
    </li>
  )
}

const WORK_PERMISSION_IDS = {
  yes: 'match.profile.yes',
  no: 'match.profile.no',
  yes_with_restrictions: 'match.profile.restricted',
} as const satisfies Record<string, MessageId>

const LANGUAGE_LEVEL_IDS = {
  none: 'profile.lang.level.none',
  basic: 'profile.lang.level.basic',
  conversational: 'profile.lang.level.conversational',
  proficient: 'profile.lang.level.proficient',
  fluent: 'profile.lang.level.fluent',
} as const satisfies Record<LanguageLevel, MessageId>

const WORK_RIGHTS_KIND_IDS = {
  permanent_residency: 'match.condition.workRights.permanent_residency',
  work_permission: 'match.condition.workRights.work_permission',
  sponsorship_to_start: 'match.condition.workRights.sponsorship_to_start',
  no_sponsorship_now_or_future: 'match.condition.workRights.no_sponsorship_now_or_future',
} as const satisfies Record<WorkRightsKind, MessageId>

// Describes a stated Job condition that has no quote, from its saved fields only.
function conditionTextOf(condition: ConditionSummary, t: ReturnType<typeof useT>, intl: IntlShape): string {
  switch (condition.family) {
    case 'language':
      return condition.level
        ? t('match.condition.languageLevel', { language: condition.language, level: t(LANGUAGE_LEVEL_IDS[condition.level]) })
        : condition.language
    case 'experience':
      return t('match.condition.experience', {
        duration: t('match.profile.experience', {
          years: Math.floor(condition.maxMonths / 12),
          months: condition.maxMonths % 12,
        }),
      })
    case 'graduationRelative':
      return t('match.condition.graduationRelative', { months: condition.months })
    case 'graduationCohort':
      return t('match.condition.graduationCohort', { year: String(condition.year) })
    case 'graduationRange': {
      const from = condition.from ? formatDate(condition.from, intl.locale) : undefined
      const to = condition.to ? formatDate(condition.to, intl.locale) : undefined
      if (from && to) {
        return t('match.condition.graduationBetween', { from, to })
      }
      return from ? t('match.condition.graduationFrom', { from }) : t('match.condition.graduationUntil', { to: to ?? '' })
    }
    case 'workRights':
      return t(WORK_RIGHTS_KIND_IDS[condition.kind])
    default:
      return t('match.condition.other')
  }
}

const DEGREE_IDS = {
  associate: 'profile.degree.associate',
  bachelor: 'profile.degree.bachelor',
  master: 'profile.degree.master',
  doctorate: 'profile.degree.doctorate',
} as const satisfies Record<DegreeLevel, MessageId>

function profileTextOf(row: EligibilityRowVm, t: ReturnType<typeof useT>, intl: IntlShape): string {
  // A suggestion is not a condition yet, so there is nothing to compare the profile with.
  if (row.jobSays.kind === 'proposal') {
    return t('match.profile.notCompared')
  }
  const says = row.profileSays
  if (says.kind === 'workPermission') {
    return t(WORK_PERMISSION_IDS[says.value as keyof typeof WORK_PERMISSION_IDS])
  }
  if (says.kind === 'boolean') {
    return t(says.value ? 'match.profile.yes' : 'match.profile.no')
  }
  if (says.kind === 'languageLevel') {
    return t(LANGUAGE_LEVEL_IDS[says.level])
  }
  if (says.kind === 'months') {
    return t('match.profile.experience', { years: Math.floor(says.months / 12), months: says.months % 12 })
  }
  if (says.kind === 'graduation') {
    const at = new Date(Date.UTC(says.year, says.month - 1, says.day ?? 1))
    const date = intl.formatDate(at, {
      timeZone: 'UTC',
      year: 'numeric',
      month: 'long',
      ...(says.day != null ? { day: 'numeric' } : {}),
    })
    return t('match.profile.graduation', { degree: t(DEGREE_IDS[says.degreeLevel]), status: says.status, date })
  }
  return t('match.profile.none')
}

// Shows the date a graduation check used and where it came from, including the assessment-date fallback.
function ReferenceLine({ reference }: { reference: ReferenceVm }) {
  const t = useT()
  const intl = useIntl()
  if (reference.kind === 'unresolvedEvent') {
    return <p className="elig-asof">{t('match.reference.unresolvedEvent', { event: reference.event })}</p>
  }
  const date = formatDate(reference.date, intl.locale)
  const text =
    reference.kind === 'assessmentDate'
      ? t('match.reference.assessmentDate', { date })
      : reference.kind === 'jobEvent'
        ? t('match.reference.jobEvent', { date })
        : t('match.reference.jobDate', { date })
  return <p className="elig-asof">{text}</p>
}

function PreferenceItem({ row }: { row: PreferenceRowVm }) {
  const t = useT()
  return (
    <li className="pref-chip">
      <span className="pk">{t(DIMENSION_IDS[row.dimension])}</span>
      <span className="pv">{t(PREFERENCE_IDS[row.state])}</span>
    </li>
  )
}
