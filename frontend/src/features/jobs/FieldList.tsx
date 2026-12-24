import { useRef, useState, type KeyboardEvent } from 'react'
import { useIntl, type IntlShape } from 'react-intl'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { DeadlineCell } from '../applications/DeadlineCell'
import { formatDate } from '../common/dates'
import type { Job, JobReviewVm } from './jobVm'
import { sourceSegments } from './sourceSegments'
import { useJobPatch, type PatchJobBody } from './useJobPatch'

type FieldKey =
  | 'title'
  | 'hiringCompany'
  | 'posterName'
  | 'posterType'
  | 'district'
  | 'workMode'
  | 'salary'
  | 'deadline'
  | 'employmentType'
  | 'experienceLevel'

export const LABEL_IDS = {
  title: 'job.field.title',
  hiringCompany: 'job.field.hiringCompany',
  posterName: 'job.field.posterName',
  posterType: 'job.field.posterType',
  district: 'job.field.district',
  workMode: 'job.field.workMode',
  salary: 'job.field.salary',
  deadline: 'job.field.deadline',
  employmentType: 'job.field.employmentType',
  experienceLevel: 'job.field.experienceLevel',
} as const satisfies Record<FieldKey, MessageId>

// Option values are the backend codes; labels are whole catalog messages.
const ENUM_OPTIONS: Partial<Record<FieldKey, Array<{ value: string; labelId: MessageId }>>> = {
  posterType: [
    { value: 'employer', labelId: 'job.enum.posterType.employer' },
    { value: 'recruiter', labelId: 'job.enum.posterType.recruiter' },
    { value: 'unknown', labelId: 'job.enum.posterType.unknown' },
  ],
  workMode: [
    { value: 'onsite', labelId: 'job.enum.workMode.onsite' },
    { value: 'hybrid', labelId: 'job.enum.workMode.hybrid' },
    { value: 'remote', labelId: 'job.enum.workMode.remote' },
  ],
  employmentType: [
    { value: 'full_time', labelId: 'job.enum.employmentType.fullTime' },
    { value: 'part_time', labelId: 'job.enum.employmentType.partTime' },
    { value: 'contract', labelId: 'job.enum.employmentType.contract' },
    { value: 'temporary', labelId: 'job.enum.employmentType.temporary' },
    { value: 'internship', labelId: 'job.enum.employmentType.internship' },
  ],
  experienceLevel: [
    { value: 'entry', labelId: 'job.enum.experienceLevel.entry' },
    { value: 'junior', labelId: 'job.enum.experienceLevel.junior' },
    { value: 'mid', labelId: 'job.enum.experienceLevel.mid' },
    { value: 'senior', labelId: 'job.enum.experienceLevel.senior' },
    { value: 'lead', labelId: 'job.enum.experienceLevel.lead' },
  ],
}

// Backend field names from a validation failure mapped onto editable rows.
const SERVER_FIELD_ROWS: Record<string, FieldKey> = {
  'fields.title': 'title',
  'fields.hiringCompany': 'hiringCompany',
  'fields.posterName': 'posterName',
  'fields.posterType': 'posterType',
  'fields.district': 'district',
  'fields.workMode': 'workMode',
  'fields.salaryMinHkdMonthly': 'salary',
  'fields.salaryMaxHkdMonthly': 'salary',
  'fields.deadline': 'deadline',
  'fields.employmentType': 'employmentType',
  'fields.experienceLevel': 'experienceLevel',
}

// Why a scalar suggestion was held back for review. Each key is written out in full for the catalog check.
const REVIEW_REASON_IDS = {
  CANDIDATE_PROTECTED: 'job.review.reason.CANDIDATE_PROTECTED',
  LEGACY_AMBIGUOUS: 'job.review.reason.LEGACY_AMBIGUOUS',
  AMBIGUOUS_ATTRIBUTION: 'job.review.reason.AMBIGUOUS_ATTRIBUTION',
  INVALID_EXTRACTED_VALUE: 'job.review.reason.INVALID_EXTRACTED_VALUE',
  QUOTE_MISMATCHES_VALUE: 'job.review.reason.QUOTE_MISMATCHES_VALUE',
  INVALID_SALARY_RANGE: 'job.review.reason.INVALID_SALARY_RANGE',
} as const satisfies Record<string, MessageId>

// A held-back scalar suggestion as plain text. Unknown shapes and labels stay visible as sent.
function proposalLabel(
  field: string,
  proposal: unknown,
  t: ReturnType<typeof useT>,
  intl: IntlShape,
): string | null {
  if (proposal == null) {
    return null
  }
  if (typeof proposal === 'number') {
    const amount = intl.formatNumber(proposal)
    if (field === 'salaryMinHkdMonthly') {
      return t('job.review.suggestedSalaryMin', { amount })
    }
    if (field === 'salaryMaxHkdMonthly') {
      return t('job.review.suggestedSalaryMax', { amount })
    }
    return t('job.review.suggestedValue', { value: amount })
  }
  if (typeof proposal !== 'string') {
    return null
  }
  const options = ENUM_OPTIONS[field as FieldKey]
  if (options) {
    const option = options.find((candidate) => candidate.value === proposal)
    return t('job.review.suggestedValue', { value: option ? t(option.labelId) : proposal })
  }
  if (field === 'deadline' && /^\d{4}-\d{2}-\d{2}$/.test(proposal)) {
    const parsed = new Date(`${proposal}T00:00:00Z`)
    if (!Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === proposal) {
      return t('job.review.suggestedValue', { value: formatDate(proposal, intl.locale) })
    }
  }
  return t('job.review.suggestedValue', { value: proposal })
}

interface Draft {
  value: string
  min: string
  max: string
}

type FieldPatch = Record<string, string | number | null>

function currentValue(job: Job, key: FieldKey): string {
  if (key === 'salary') {
    return ''
  }
  return job[key] ?? ''
}

function draftFor(job: Job, key: FieldKey): Draft {
  return {
    value: currentValue(job, key),
    min: job.salaryMinHkdMonthly?.toString() ?? '',
    max: job.salaryMaxHkdMonthly?.toString() ?? '',
  }
}

function patchFor(key: FieldKey, draft: Draft): FieldPatch {
  if (key === 'salary') {
    return {
      salaryMinHkdMonthly: draft.min.trim() === '' ? null : Number(draft.min),
      salaryMaxHkdMonthly: draft.max.trim() === '' ? null : Number(draft.max),
    }
  }
  const trimmed = draft.value.trim()
  return { [key]: trimmed === '' ? null : trimmed }
}

function originMessage(origin: string): MessageId {
  if (origin === 'extracted') {
    return 'job.origin.extracted'
  }
  return origin === 'user_edited' ? 'job.origin.userEdited' : 'job.origin.manual'
}

function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

function usableSpan(job: Job, review: JobReviewVm | undefined): boolean {
  if (!job.rawText || !review?.span || !review.quote) {
    return false
  }
  const { start, end } = review.span
  if (
    (job.sanitizations ?? []).some(
      (notice) =>
        notice.reason === 'apparent_model_instruction' &&
        notice.start != null &&
        notice.end != null &&
        start < notice.end &&
        notice.start < end,
    )
  ) {
    return false
  }
  return sourceSegments(job.rawText, [{ id: 'review', start, end, quote: review.quote }]).some(
    (segment) => segment.id === 'review',
  )
}

export function FieldList({ job, onShowSource }: { job: Job; onShowSource?: (field: string) => void }) {
  const t = useT()
  const intl = useIntl()
  const save = useJobPatch(job.id)
  const [editing, setEditing] = useState<FieldKey | null>(null)
  const [draft, setDraft] = useState<Draft>({ value: '', min: '', max: '' })
  const [rowErrors, setRowErrors] = useState<Partial<Record<FieldKey, string>>>({})
  const [formError, setFormError] = useState<ProblemBody | null>(null)
  // The row whose Edit button takes focus back once its editor has closed.
  const returnFocusTo = useRef<FieldKey | null>(null)

  function close() {
    returnFocusTo.current = editing
    setEditing(null)
  }

  function startEdit(key: FieldKey) {
    setEditing(key)
    setDraft(draftFor(job, key))
    setRowErrors({})
    setFormError(null)
  }

  function cancel() {
    close()
    setRowErrors({})
  }

  function commit(key: FieldKey) {
    const body: PatchJobBody = { fields: patchFor(key, draft) }
    save.mutate(body, {
      onSuccess: () => {
        close()
        setRowErrors({})
        setFormError(null)
      },
      onError: (error) => {
        const problem = problemOf(error)
        const mapped: Partial<Record<FieldKey, string>> = {}
        for (const item of problem?.errors ?? []) {
          const row = item.field ? SERVER_FIELD_ROWS[item.field] : undefined
          if (row) {
            mapped[row] = t(fieldErrorMessageId(item.code))
          }
        }
        if (Object.keys(mapped).length > 0) {
          setRowErrors(mapped)
        } else {
          setFormError(problem)
        }
      },
    })
  }

  function onKey(event: KeyboardEvent, key: FieldKey) {
    if (event.key === 'Escape') {
      cancel()
    } else if (event.key === 'Enter') {
      commit(key)
    }
  }

  function renderEditor(key: FieldKey) {
    const label = t(LABEL_IDS[key])
    const error = rowErrors[key]
    const options = ENUM_OPTIONS[key]
    let input
    if (key === 'salary') {
      input = (
        <div className="od-row">
          <input
            className="input"
            type="number"
            aria-label={t('job.field.salaryMin')}
            autoFocus
            value={draft.min}
            onChange={(event) => setDraft({ ...draft, min: event.target.value })}
            onKeyDown={(event) => onKey(event, key)}
          />
          <input
            className="input"
            type="number"
            aria-label={t('job.field.salaryMax')}
            value={draft.max}
            onChange={(event) => setDraft({ ...draft, max: event.target.value })}
            onKeyDown={(event) => onKey(event, key)}
          />
        </div>
      )
    } else if (options) {
      input = (
        <select
          className="select"
          aria-label={label}
          autoFocus
          value={draft.value}
          onChange={(event) => setDraft({ ...draft, value: event.target.value })}
          // Enter belongs to the list of options here, so only Escape is handled.
          onKeyDown={(event) => {
            if (event.key === 'Escape') {
              cancel()
            }
          }}
        >
          <option value="">{t('job.field.notSet')}</option>
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {t(option.labelId)}
            </option>
          ))}
        </select>
      )
    } else {
      input = (
        <input
          className="input"
          type={key === 'deadline' ? 'date' : 'text'}
          aria-label={label}
          aria-invalid={error ? 'true' : undefined}
          autoFocus
          value={draft.value}
          onChange={(event) => setDraft({ ...draft, value: event.target.value })}
          onKeyDown={(event) => onKey(event, key)}
        />
      )
    }
    return (
      <div className="edit-inline">
        {input}
        {error ? <span className="field-error">{error}</span> : null}
        <div className="od-row">
          <button type="button" className="btn btn-sm btn-primary" onClick={() => commit(key)}>
            {t('job.field.save')}
          </button>
          <button type="button" className="btn btn-sm" onClick={cancel}>
            {t('job.field.cancel')}
          </button>
          <span className="help">{t('job.field.hint')}</span>
        </div>
      </div>
    )
  }

  function renderValue(key: FieldKey) {
    if (key === 'salary') {
      // The server sends null for an unset bound; an older or partial body may omit it.
      const bounds = [job.salaryMinHkdMonthly, job.salaryMaxHkdMonthly].filter((n) => n != null)
      if (bounds.length === 0) {
        return <span className="v empty">{t('job.field.notSet')}</span>
      }
      return <span className="v">{bounds.join(' – ')}</span>
    }
    const raw = job[key]
    if (!raw) {
      return <span className="v empty">{t('job.field.notSet')}</span>
    }
    if (key === 'deadline') {
      return (
        <span className="v">
          <DeadlineCell deadline={raw} />
        </span>
      )
    }
    const option = ENUM_OPTIONS[key]?.find((o) => o.value === raw)
    return <span className="v">{option ? t(option.labelId) : raw}</span>
  }

  const keys = Object.keys(LABEL_IDS) as FieldKey[]
  return (
    <section className="card" aria-label={t('job.fields.label')}>
      {formError ? (
        <div style={{ padding: 16 }}>
          <ErrorNotice problem={formError} />
        </div>
      ) : null}
      <div className="field-list">
        {keys.map((key) => {
          const label = t(LABEL_IDS[key])
          const reviews = job.reviews ?? []
          const sources = key === 'salary'
            ? [
                {
                  field: 'salaryMinHkdMonthly',
                  origin: job.fieldOrigins?.salaryMinHkdMonthly ?? null,
                  originLabelId: 'job.field.salaryMinOrigin' as MessageId,
                  quoteAriaId: 'job.review.showSalaryMinQuote' as MessageId,
                  review: reviews.find((r) => r.field === 'salaryMinHkdMonthly') ?? null,
                },
                {
                  field: 'salaryMaxHkdMonthly',
                  origin: job.fieldOrigins?.salaryMaxHkdMonthly ?? null,
                  originLabelId: 'job.field.salaryMaxOrigin' as MessageId,
                  quoteAriaId: 'job.review.showSalaryMaxQuote' as MessageId,
                  review: reviews.find((r) => r.field === 'salaryMaxHkdMonthly') ?? null,
                },
              ]
            : [
                {
                  field: key,
                  origin: job.fieldOrigins?.[key] ?? null,
                  originLabelId: null,
                  quoteAriaId: null,
                  review: reviews.find((r) => r.field === key) ?? null,
                },
              ]
          return (
            <div className="field-row" id={`field-${key}`} key={key}>
              <div className="f-label">{label}</div>
              <div className="f-value">
                {editing === key ? renderEditor(key) : renderValue(key)}
                {editing !== key
                  ? sources.map(({ field, review }) => {
                      if (!review) return null
                      const verified = review.quoteStatus === 'verified'
                      const navigable = verified && usableSpan(job, review)
                      const needsReview = review.reviewState === 'needs_review'
                      const suggestion = needsReview ? proposalLabel(field, review.proposal, t, intl) : null
                      const reasonId =
                        needsReview && review.reasonCode && Object.hasOwn(REVIEW_REASON_IDS, review.reasonCode)
                          ? REVIEW_REASON_IDS[review.reasonCode as keyof typeof REVIEW_REASON_IDS]
                          : null
                      const suggestedLine = suggestion ? (
                        <span className="suggested-val">{suggestion}</span>
                      ) : null
                      const reasonLine = reasonId ? <span className="review-reason">{t(reasonId)}</span> : null
                      return (
                        <div key={field}>
                          {verified && needsReview ? (
                            <div className="quote-block verified">
                              <span>{t('job.review.verifiedNeedsReview')}</span>
                              {suggestedLine}
                              {reasonLine}
                            </div>
                          ) : null}
                          {verified && !navigable ? (
                            <div className="quote-block verified">
                              <span>{t('job.review.verifiedNoSpan')}</span>
                            </div>
                          ) : null}
                          {review.quoteStatus === 'none' ? (
                            <div className="quote-block">
                              <span>{t('job.review.noQuote')}</span>
                              {suggestedLine}
                              {reasonLine}
                            </div>
                          ) : null}
                          {review.quoteStatus === 'unverified' ? (
                            <div className="quote-block unverified">
                              {review.quote ? <span>{t('job.review.quoted', { quote: review.quote })}</span> : null}
                              <span className="q-cta">{t('job.review.unverified')}</span>
                              {suggestedLine}
                              {reasonLine}
                            </div>
                          ) : null}
                        </div>
                      )
                    })
                  : null}
              </div>
              <div className="f-meta">
                {sources.map(({ field, origin, originLabelId }) =>
                  origin ? (
                    <span className="tag tag-origin" key={field}>
                      {originLabelId
                        ? t(originLabelId, { origin: t(originMessage(origin)) })
                        : t(originMessage(origin))}
                    </span>
                  ) : null,
                )}
                {editing !== key
                  ? sources.map(({ field, review, quoteAriaId }) => {
                      if (!review) return null
                      const navigable = review.quoteStatus === 'verified' && usableSpan(job, review)
                      const needsReview = review.reviewState === 'needs_review'
                      return (
                        <span className="od-cluster" key={field}>
                          {needsReview ? <span className="tag tag-review">{t('job.review.needsReview')}</span> : null}
                          {navigable ? (
                            <button
                              type="button"
                              className="quote-btn"
                              data-source-field={field}
                              aria-label={
                                quoteAriaId
                                  ? t(quoteAriaId)
                                  : t('job.review.showQuote', { field: label })
                              }
                              onClick={() => onShowSource?.(field)}
                            >
                              {t('job.review.quote')}
                            </button>
                          ) : null}
                        </span>
                      )
                    })
                  : null}
                {editing === key ? null : (
                  <button
                    type="button"
                    className="btn btn-sm btn-ghost"
                    aria-label={t('job.field.edit', { field: label })}
                    ref={(button) => {
                      if (button && returnFocusTo.current === key) {
                        returnFocusTo.current = null
                        button.focus()
                      }
                    }}
                    onClick={() => startEdit(key)}
                  >
                    {t('job.field.editShort')}
                  </button>
                )}
              </div>
            </div>
          )
        })}
      </div>
    </section>
  )
}
