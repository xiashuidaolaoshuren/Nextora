import { useRef, useState, type ReactNode } from 'react'
import type { ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import type { Job } from './jobVm'
import { PendingListReviews, type PendingSuggestion } from './PendingListReviews'
import { SuggestionForm } from './SuggestionForm'
import { useJobPatch } from './useJobPatch'

const WORK_RIGHTS_KINDS = [
  'permanent_residency',
  'work_permission',
  'sponsorship_to_start',
  'no_sponsorship_now_or_future',
] as const
type WorkRightsKind = (typeof WORK_RIGHTS_KINDS)[number]

const WORK_RIGHTS_KIND_IDS: Record<WorkRightsKind, MessageId> = {
  permanent_residency: 'job.workRights.kind.permanent_residency',
  work_permission: 'job.workRights.kind.work_permission',
  sponsorship_to_start: 'job.workRights.kind.sponsorship_to_start',
  no_sponsorship_now_or_future: 'job.workRights.kind.no_sponsorship_now_or_future',
}

type WorkRightsInput = {
  kind: WorkRightsKind
  timing?: string | null
  quotedSentence?: string | null
}

function WorkRightsSuggestion({
  jobId,
  suggestion,
  existing,
}: {
  jobId: string
  suggestion: PendingSuggestion
  existing: WorkRightsInput[]
}) {
  const t = useT()
  const [kind, setKind] = useState<'' | WorkRightsKind>('')
  return (
    <SuggestionForm
      jobId={jobId}
      suggestion={suggestion}
      build={(quote) =>
        kind === ''
          ? t('job.suggestion.incomplete')
          : { workRightsRestrictions: [...existing, { kind, ...(quote ? { quotedSentence: quote } : {}) }] }
      }
    >
      <div className="req-add">
        <select
          className="select"
          aria-label={t('job.workRights.kindLabel')}
          value={kind}
          onChange={(event) => setKind(event.target.value as '' | WorkRightsKind)}
        >
          <option value="">{t('job.suggestion.choose')}</option>
          {WORK_RIGHTS_KINDS.map((value) => (
            <option key={value} value={value}>
              {t(WORK_RIGHTS_KIND_IDS[value])}
            </option>
          ))}
        </select>
      </div>
    </SuggestionForm>
  )
}

export function WorkRightsEditor({ job }: { job: Job }) {
  const t = useT()
  const patch = useJobPatch(job.id)
  const conditions = job.workRightsRestrictions ?? []
  const [kind, setKind] = useState<WorkRightsKind>('permanent_residency')
  const [timing, setTiming] = useState('current')
  const [editingId, setEditingId] = useState<string | null>(null)
  const [editKind, setEditKind] = useState<WorkRightsKind>('permanent_residency')
  const [editTiming, setEditTiming] = useState('')
  const [error, setError] = useState<ProblemBody | null>(null)
  const returnFocus = useRef<string | null>(null)

  function payload(items: typeof conditions): WorkRightsInput[] {
    return items.map((item) => {
      const trimmedTiming = item.timing?.trim() ?? ''
      return {
        kind: item.kind as WorkRightsKind,
        ...(trimmedTiming ? { timing: trimmedTiming } : {}),
        ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
      }
    })
  }

  function send(next: WorkRightsInput[], onSuccess?: () => void) {
    setError(null)
    patch.mutate(
      { workRightsRestrictions: next },
      { onSuccess, onError: (e) => setError(e as ProblemBody) },
    )
  }

  function add() {
    const trimmed = timing.trim()
    send(
      [
        ...payload(conditions),
        { kind, ...(trimmed ? { timing: trimmed } : {}) },
      ],
      () => setTiming('current'),
    )
  }

  function startEdit(item: (typeof conditions)[number]) {
    setEditingId(item.id)
    returnFocus.current = null
    setEditKind(item.kind as WorkRightsKind)
    setEditTiming(item.timing ?? '')
    setError(null)
  }

  function cancel() {
    returnFocus.current = editingId
    setEditingId(null)
  }

  function save(id: string) {
    const trimmed = editTiming.trim()
    send(
      conditions.map((item) =>
        item.id === id
          ? { kind: editKind, ...(trimmed ? { timing: trimmed } : {}) }
          : {
              kind: item.kind as WorkRightsKind,
              ...(item.timing?.trim() ? { timing: item.timing.trim() } : {}),
              ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
            },
      ),
      () => {
        returnFocus.current = id
        setEditingId(null)
      },
    )
  }

  function remove(id: string) {
    send(
      conditions
        .filter((item) => item.id !== id)
        .map((item) => ({
          kind: item.kind as WorkRightsKind,
          ...(item.timing?.trim() ? { timing: item.timing.trim() } : {}),
          ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
        })),
    )
  }

  function kindLabel(value: string): string {
    return t(WORK_RIGHTS_KIND_IDS[value as WorkRightsKind] ?? 'match.condition.other')
  }

  return (
    <>
      <div className="card-head">
        <h2>{t('job.workRights.title')}</h2>
      </div>
      <div style={{ padding: 16, display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 12 }}>
        {error ? <ErrorNotice problem={error} /> : null}
        {conditions.length === 0 ? <p className="muted">{t('job.workRights.empty')}</p> : null}
        <ul className="req-list">
          {conditions.map((item) => (
            <li className="req-item" key={item.id}>
              {editingId === item.id ? (
                <div className="req-add">
                  <select
                    className="select"
                    aria-label={t('job.workRights.editKind')}
                    value={editKind}
                    onChange={(event) => setEditKind(event.target.value as WorkRightsKind)}
                  >
                    {WORK_RIGHTS_KINDS.map((value) => (
                      <option key={value} value={value}>
                        {t(WORK_RIGHTS_KIND_IDS[value])}
                      </option>
                    ))}
                  </select>
                  <input
                    className="input"
                    type="text"
                    aria-label={t('job.workRights.editTiming')}
                    placeholder={t('job.workRights.timingPlaceholder')}
                    value={editTiming}
                    onChange={(event) => setEditTiming(event.target.value)}
                  />
                  <button
                    type="button"
                    className="btn btn-sm btn-primary"
                    disabled={patch.isPending}
                    onClick={() => save(item.id)}
                  >
                    {t('job.workRights.save')}
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm"
                    disabled={patch.isPending}
                    onClick={cancel}
                  >
                    {t('job.workRights.cancel')}
                  </button>
                </div>
              ) : (
                <>
                  <span>
                    {item.timing
                      ? t('job.workRights.summary', { kind: kindLabel(item.kind), timing: item.timing })
                      : kindLabel(item.kind)}
                  </span>
                  <div className="od-cluster">
                    <button
                      type="button"
                      className="btn btn-sm btn-ghost"
                      aria-label={t('job.workRights.edit', { kind: kindLabel(item.kind) })}
                      ref={(button) => {
                        if (button && returnFocus.current === item.id) {
                          returnFocus.current = null
                          button.focus()
                        }
                      }}
                      disabled={patch.isPending}
                      onClick={() => startEdit(item)}
                    >
                      {t('job.field.editShort')}
                    </button>
                    <button
                      type="button"
                      className="icon-btn"
                      aria-label={t('job.workRights.remove', { kind: kindLabel(item.kind) })}
                      disabled={patch.isPending}
                      onClick={() => remove(item.id)}
                    >
                      <CloseIcon />
                    </button>
                  </div>
                </>
              )}
            </li>
          ))}
        </ul>
        <PendingListReviews
          job={job}
          field="workRightsRestrictions"
          renderForm={(suggestion) => (
            <WorkRightsSuggestion
              key={suggestion.itemId}
              jobId={job.id}
              suggestion={suggestion}
              existing={payload(conditions)}
            />
          )}
        />
        <div className="req-add">
          <select
            className="select"
            aria-label={t('job.workRights.kindLabel')}
            value={kind}
            onChange={(event) => setKind(event.target.value as WorkRightsKind)}
          >
            {WORK_RIGHTS_KINDS.map((value) => (
              <option key={value} value={value}>
                {t(WORK_RIGHTS_KIND_IDS[value])}
              </option>
            ))}
          </select>
          <input
            className="input"
            type="text"
            aria-label={t('job.workRights.timingLabel')}
            placeholder={t('job.workRights.timingPlaceholder')}
            value={timing}
            onChange={(event) => setTiming(event.target.value)}
          />
          <button
            type="button"
            className="btn btn-sm"
            disabled={patch.isPending}
            onClick={add}
          >
            {t('job.workRights.add')}
          </button>
        </div>
      </div>
    </>
  )
}

const WINDOW_KINDS = ['relative', 'cohort', 'date_range'] as const
type WindowKind = (typeof WINDOW_KINDS)[number]
const DEGREE_LEVELS = ['associate', 'bachelor', 'master', 'doctorate'] as const
type DegreeLevel = (typeof DEGREE_LEVELS)[number]
const DEGREE_IDS: Record<DegreeLevel, MessageId> = {
  associate: 'profile.degree.associate',
  bachelor: 'profile.degree.bachelor',
  master: 'profile.degree.master',
  doctorate: 'profile.degree.doctorate',
}
const WINDOW_IDS: Record<WindowKind, MessageId> = {
  relative: 'job.graduation.window.relative',
  cohort: 'job.graduation.window.cohort',
  date_range: 'job.graduation.window.date_range',
}

type GraduationInput = {
  acceptsExpected: boolean
  windowKind: WindowKind
  relativeMonths?: number | null
  cohortYear?: number | null
  dateFrom?: string | null
  dateTo?: string | null
  degreeLevel?: DegreeLevel | null
  referenceDate?: string | null
  referenceEvent?: string | null
  quotedSentence?: string | null
}

type GraduationDraft = {
  acceptsExpected: boolean
  // Blank only while turning a suggestion into a condition, where nothing is preselected.
  windowKind: '' | WindowKind
  relativeMonths: string
  cohortYear: string
  dateFrom: string
  dateTo: string
  degreeLevel: '' | DegreeLevel
  referenceDate: string
  referenceEvent: string
}

const EMPTY_GRADUATION: GraduationDraft = {
  acceptsExpected: false,
  windowKind: 'relative',
  relativeMonths: '',
  cohortYear: '',
  dateFrom: '',
  dateTo: '',
  degreeLevel: '',
  referenceDate: '',
  referenceEvent: '',
}

function graduationDraftOf(item: NonNullable<Job['graduationConditions']>[number]): GraduationDraft {
  return {
    acceptsExpected: Boolean(item.acceptsExpected),
    windowKind: item.windowKind as WindowKind,
    relativeMonths: item.relativeMonths == null ? '' : String(item.relativeMonths),
    cohortYear: item.cohortYear == null ? '' : String(item.cohortYear),
    dateFrom: item.dateFrom ?? '',
    dateTo: item.dateTo ?? '',
    degreeLevel: (item.degreeLevel ?? '') as '' | DegreeLevel,
    referenceDate: item.referenceDate ?? '',
    referenceEvent: item.referenceEvent ?? '',
  }
}

function normalizeGraduation(item: NonNullable<Job['graduationConditions']>[number]): GraduationInput {
  const input: GraduationInput = {
    acceptsExpected: Boolean(item.acceptsExpected),
    windowKind: item.windowKind as WindowKind,
  }
  if (item.windowKind === 'relative') {
    if (item.relativeMonths != null) input.relativeMonths = item.relativeMonths
    if (item.referenceDate) input.referenceDate = item.referenceDate
    if (item.referenceEvent) input.referenceEvent = item.referenceEvent
  } else if (item.windowKind === 'cohort') {
    if (item.cohortYear != null) input.cohortYear = item.cohortYear
  } else if (item.windowKind === 'date_range') {
    if (item.dateFrom) input.dateFrom = item.dateFrom
    if (item.dateTo) input.dateTo = item.dateTo
  }
  if (item.degreeLevel) input.degreeLevel = item.degreeLevel as DegreeLevel
  if (item.quotedSentence) input.quotedSentence = item.quotedSentence
  return input
}

// Holds the blank draft of one suggestion's form.
function GraduationSuggestion({
  children,
}: {
  children: (draft: GraduationDraft, setDraft: (next: GraduationDraft) => void) => ReactNode
}) {
  const [draft, setDraft] = useState<GraduationDraft>({ ...EMPTY_GRADUATION, windowKind: '' })
  return children(draft, setDraft)
}

export function GraduationEditor({ job }: { job: Job }) {
  const t = useT()
  const patch = useJobPatch(job.id)
  const conditions = job.graduationConditions ?? []
  const [addDraft, setAddDraft] = useState<GraduationDraft>({ ...EMPTY_GRADUATION })
  const [editDraft, setEditDraft] = useState<GraduationDraft>({ ...EMPTY_GRADUATION })
  const [editingId, setEditingId] = useState<string | null>(null)
  const [error, setError] = useState<ProblemBody | null>(null)
  const [fieldError, setFieldError] = useState<string | null>(null)
  const returnFocus = useRef<string | null>(null)

  function validate(draft: GraduationDraft): string | null {
    if (draft.windowKind === '') {
      return t('job.suggestion.incomplete')
    }
    if (draft.windowKind === 'relative') {
      const months = Number(draft.relativeMonths)
      if (draft.relativeMonths.trim() === '' || !Number.isInteger(months) || months < 0) {
        return t('job.graduation.invalidMonths')
      }
    } else if (draft.windowKind === 'cohort') {
      const year = Number(draft.cohortYear)
      if (draft.cohortYear.trim() === '' || !Number.isInteger(year) || year < 1900 || year > 2100) {
        return t('job.graduation.invalidYear')
      }
    } else if (!draft.dateFrom && !draft.dateTo) {
      return t('job.graduation.missingDates')
    } else if (draft.dateFrom && draft.dateTo && draft.dateFrom > draft.dateTo) {
      return t('job.graduation.invalidRange')
    }
    return null
  }

  function inputFromDraft(draft: GraduationDraft, quotedSentence?: string): GraduationInput {
    const input: GraduationInput = {
      acceptsExpected: draft.acceptsExpected,
      // validate() has rejected a blank window before this runs.
      windowKind: draft.windowKind as WindowKind,
    }
    if (draft.windowKind === 'relative') {
      input.relativeMonths = Number(draft.relativeMonths)
      if (draft.referenceDate) input.referenceDate = draft.referenceDate
      if (draft.referenceEvent) input.referenceEvent = draft.referenceEvent
    } else if (draft.windowKind === 'cohort') {
      input.cohortYear = Number(draft.cohortYear)
    } else {
      if (draft.dateFrom) input.dateFrom = draft.dateFrom
      if (draft.dateTo) input.dateTo = draft.dateTo
    }
    if (draft.degreeLevel) input.degreeLevel = draft.degreeLevel
    if (quotedSentence) input.quotedSentence = quotedSentence
    return input
  }

  function send(next: GraduationInput[], onSuccess?: () => void) {
    setError(null)
    setFieldError(null)
    patch.mutate(
      { graduationConditions: next },
      { onSuccess, onError: (e) => setError(e as ProblemBody) },
    )
  }

  function add() {
    const invalid = validate(addDraft)
    if (invalid) {
      setFieldError(invalid)
      return
    }
    send([...conditions.map(normalizeGraduation), inputFromDraft(addDraft)], () => {
      setAddDraft({ ...EMPTY_GRADUATION })
    })
  }

  function startEdit(item: NonNullable<Job['graduationConditions']>[number]) {
    setEditingId(item.id)
    returnFocus.current = null
    setEditDraft(graduationDraftOf(item))
    setError(null)
    setFieldError(null)
  }

  function cancel() {
    returnFocus.current = editingId
    setEditingId(null)
    setFieldError(null)
  }

  function save(id: string) {
    const invalid = validate(editDraft)
    if (invalid) {
      setFieldError(invalid)
      return
    }
    send(
      conditions.map((item) =>
        item.id === id
          ? inputFromDraft(editDraft)
          : normalizeGraduation(item),
      ),
      () => {
        returnFocus.current = id
        setEditingId(null)
      },
    )
  }

  function remove(id: string) {
    send(conditions.filter((item) => item.id !== id).map(normalizeGraduation))
  }

  function summary(item: NonNullable<Job['graduationConditions']>[number]): string {
    if (item.windowKind === 'relative' && item.relativeMonths != null) {
      return t('match.condition.graduationRelative', { months: item.relativeMonths })
    }
    if (item.windowKind === 'cohort' && item.cohortYear != null) {
      return t('match.condition.graduationCohort', { year: item.cohortYear })
    }
    if (item.windowKind === 'date_range') {
      if (item.dateFrom && item.dateTo) {
        return t('match.condition.graduationBetween', { from: item.dateFrom, to: item.dateTo })
      }
      if (item.dateFrom) return t('match.condition.graduationFrom', { from: item.dateFrom })
      if (item.dateTo) return t('match.condition.graduationUntil', { to: item.dateTo })
    }
    return t('match.condition.other')
  }

  function fields(draft: GraduationDraft, setDraft: (next: GraduationDraft) => void) {
    const referenceEvents = ['', 'application_deadline', 'start_date']
    if (draft.referenceEvent && !referenceEvents.includes(draft.referenceEvent)) {
      referenceEvents.push(draft.referenceEvent)
    }
    return (
      <div className="req-add">
        <select
          className="select"
          aria-label={t('job.graduation.window')}
          value={draft.windowKind}
          onChange={(event) => setDraft({ ...draft, windowKind: event.target.value as WindowKind })}
        >
          {draft.windowKind === '' ? <option value="">{t('job.suggestion.choose')}</option> : null}
          {WINDOW_KINDS.map((value) => (
            <option key={value} value={value}>
              {t(WINDOW_IDS[value])}
            </option>
          ))}
        </select>
        {draft.windowKind === 'relative' ? (
          <>
            <input
              className="input"
              type="number"
              min={0}
              aria-label={t('job.graduation.months')}
              value={draft.relativeMonths}
              onChange={(event) => setDraft({ ...draft, relativeMonths: event.target.value })}
            />
            <input
              className="input"
              type="date"
              aria-label={t('job.graduation.referenceDate')}
              value={draft.referenceDate}
              onChange={(event) => setDraft({ ...draft, referenceDate: event.target.value })}
            />
            <select
              className="select"
              aria-label={t('job.graduation.referenceEvent')}
              value={draft.referenceEvent}
              onChange={(event) => setDraft({ ...draft, referenceEvent: event.target.value })}
            >
              <option value="">{t('job.graduation.referenceEvent.none')}</option>
              <option value="application_deadline">{t('job.graduation.referenceEvent.application_deadline')}</option>
              <option value="start_date">{t('job.graduation.referenceEvent.other')}</option>
              {draft.referenceEvent && !['', 'application_deadline', 'start_date'].includes(draft.referenceEvent) ? (
                <option value={draft.referenceEvent}>{t('job.graduation.referenceEvent.other')}</option>
              ) : null}
            </select>
          </>
        ) : null}
        {draft.windowKind === 'cohort' ? (
          <input
            className="input"
            type="number"
            aria-label={t('job.graduation.year')}
            value={draft.cohortYear}
            onChange={(event) => setDraft({ ...draft, cohortYear: event.target.value })}
          />
        ) : null}
        {draft.windowKind === 'date_range' ? (
          <>
            <input
              className="input"
              type="date"
              aria-label={t('job.graduation.from')}
              value={draft.dateFrom}
              onChange={(event) => setDraft({ ...draft, dateFrom: event.target.value })}
            />
            <input
              className="input"
              type="date"
              aria-label={t('job.graduation.to')}
              value={draft.dateTo}
              onChange={(event) => setDraft({ ...draft, dateTo: event.target.value })}
            />
          </>
        ) : null}
        <select
          className="select"
          aria-label={t('job.graduation.degree')}
          value={draft.degreeLevel}
          onChange={(event) => setDraft({ ...draft, degreeLevel: event.target.value as '' | DegreeLevel })}
        >
          <option value="">{t('job.graduation.degreeAny')}</option>
          {DEGREE_LEVELS.map((value) => (
            <option key={value} value={value}>
              {t(DEGREE_IDS[value])}
            </option>
          ))}
        </select>
        <label className="od-row">
          <input
            type="checkbox"
            checked={draft.acceptsExpected}
            onChange={(event) => setDraft({ ...draft, acceptsExpected: event.target.checked })}
          />
          <span>{t('job.graduation.acceptsExpected')}</span>
        </label>
      </div>
    )
  }

  return (
    <>
      <div className="card-head">
        <h2>{t('job.graduation.title')}</h2>
      </div>
      <div style={{ padding: 16, display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 12 }}>
        {error ? <ErrorNotice problem={error} /> : null}
        {conditions.length === 0 ? <p className="muted">{t('job.graduation.empty')}</p> : null}
        <ul className="req-list">
          {conditions.map((item) => (
            <li className="req-item" key={item.id}>
              {editingId === item.id ? (
                <div style={{ display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 8 }}>
                  {fields(editDraft, setEditDraft)}
                  <div className="od-cluster">
                    <button
                      type="button"
                      className="btn btn-sm btn-primary"
                      disabled={patch.isPending}
                      onClick={() => save(item.id)}
                    >
                      {t('job.graduation.save')}
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm"
                      disabled={patch.isPending}
                      onClick={cancel}
                    >
                      {t('job.graduation.cancel')}
                    </button>
                  </div>
                </div>
              ) : (
                <>
                  <span>{summary(item)}</span>
                  <div className="od-cluster">
                    <button
                      type="button"
                      className="btn btn-sm btn-ghost"
                      aria-label={t('job.graduation.edit', { summary: summary(item) })}
                      ref={(button) => {
                        if (button && returnFocus.current === item.id) {
                          returnFocus.current = null
                          button.focus()
                        }
                      }}
                      disabled={patch.isPending}
                      onClick={() => startEdit(item)}
                    >
                      {t('job.field.editShort')}
                    </button>
                    <button
                      type="button"
                      className="icon-btn"
                      aria-label={t('job.graduation.remove', { summary: summary(item) })}
                      disabled={patch.isPending}
                      onClick={() => remove(item.id)}
                    >
                      <CloseIcon />
                    </button>
                  </div>
                </>
              )}
            </li>
          ))}
        </ul>
        <PendingListReviews
          job={job}
          field="graduationConditions"
          renderForm={(suggestion) => (
            <GraduationSuggestion key={suggestion.itemId}>
              {(draft, setDraft) => (
                <SuggestionForm
                  jobId={job.id}
                  suggestion={suggestion}
                  build={(quote) =>
                    validate(draft) ?? {
                      graduationConditions: [...conditions.map(normalizeGraduation), inputFromDraft(draft, quote)],
                    }
                  }
                >
                  {fields(draft, setDraft)}
                </SuggestionForm>
              )}
            </GraduationSuggestion>
          )}
        />
        {editingId === null ? (
          <div style={{ display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 8 }}>
            {fields(addDraft, setAddDraft)}
            <div className="od-cluster">
              <button type="button" className="btn btn-sm" disabled={patch.isPending} onClick={add}>
                {t('job.graduation.add')}
              </button>
            </div>
          </div>
        ) : null}
        {fieldError ? <span className="field-error">{fieldError}</span> : null}
      </div>
    </>
  )
}

type ExperienceInput = {
  maxMonths: number
  scope?: string | null
  quotedSentence?: string | null
}
type ExperienceScopeChoice = 'total_full_time' | 'other'

function ExperienceSuggestion({
  jobId,
  suggestion,
  existing,
}: {
  jobId: string
  suggestion: PendingSuggestion
  existing: ExperienceInput[]
}) {
  const t = useT()
  const [months, setMonths] = useState('')
  const [scope, setScope] = useState<'' | ExperienceScopeChoice>('')
  return (
    <SuggestionForm
      jobId={jobId}
      suggestion={suggestion}
      build={(quote) => {
        const value = Number(months)
        if (months.trim() === '' || !Number.isInteger(value) || value < 0) return t('job.experience.invalidMonths')
        if (scope === '') return t('job.suggestion.incomplete')
        return {
          experienceCaps: [...existing, { maxMonths: value, scope, ...(quote ? { quotedSentence: quote } : {}) }],
        }
      }}
    >
      <div className="req-add">
        <input
          className="input"
          type="number"
          min={0}
          aria-label={t('job.experience.maxMonths')}
          value={months}
          onChange={(event) => setMonths(event.target.value)}
        />
        <select
          className="select"
          aria-label={t('job.experience.scope')}
          value={scope}
          onChange={(event) => setScope(event.target.value as '' | ExperienceScopeChoice)}
        >
          <option value="">{t('job.suggestion.choose')}</option>
          <option value="total_full_time">{t('job.experience.scope.total_full_time')}</option>
          <option value="other">{t('job.experience.scope.other')}</option>
        </select>
      </div>
    </SuggestionForm>
  )
}

export function ExperienceEditor({ job }: { job: Job }) {
  const t = useT()
  const patch = useJobPatch(job.id)
  const conditions = job.experienceCaps ?? []
  const [addMonths, setAddMonths] = useState('')
  const [addScope, setAddScope] = useState<ExperienceScopeChoice>('total_full_time')
  const [editingId, setEditingId] = useState<string | null>(null)
  const [editMonths, setEditMonths] = useState('')
  const [editScope, setEditScope] = useState<ExperienceScopeChoice>('total_full_time')
  const [error, setError] = useState<ProblemBody | null>(null)
  const [fieldError, setFieldError] = useState<string | null>(null)
  const returnFocus = useRef<string | null>(null)

  function normalizeExperience(item: NonNullable<Job['experienceCaps']>[number]): ExperienceInput {
    return {
      maxMonths: item.maxMonths,
      ...(item.scope ? { scope: item.scope } : {}),
      ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
    }
  }

  function validMonths(raw: string): number | null {
    const value = Number(raw)
    if (raw.trim() === '' || !Number.isInteger(value) || value < 0) return null
    return value
  }

  function send(next: ExperienceInput[], onSuccess?: () => void) {
    setError(null)
    setFieldError(null)
    patch.mutate(
      { experienceCaps: next },
      { onSuccess, onError: (e) => setError(e as ProblemBody) },
    )
  }

  function add() {
    const months = validMonths(addMonths)
    if (months === null) {
      setFieldError(t('job.experience.invalidMonths'))
      return
    }
    send(
      [
        ...conditions.map(normalizeExperience),
        { maxMonths: months, scope: addScope === 'total_full_time' ? 'total_full_time' : 'other' },
      ],
      () => {
        setAddMonths('')
        setAddScope('total_full_time')
      },
    )
  }

  function startEdit(item: NonNullable<Job['experienceCaps']>[number]) {
    setEditingId(item.id)
    returnFocus.current = null
    setEditMonths(String(item.maxMonths))
    setEditScope(item.scope === 'total_full_time' ? 'total_full_time' : 'other')
    setError(null)
    setFieldError(null)
  }

  function cancel() {
    returnFocus.current = editingId
    setEditingId(null)
    setFieldError(null)
  }

  function save(id: string) {
    const months = validMonths(editMonths)
    if (months === null) {
      setFieldError(t('job.experience.invalidMonths'))
      return
    }
    send(
      conditions.map((item) => {
        if (item.id !== id) return normalizeExperience(item)
        const scope =
          editScope === 'total_full_time'
            ? 'total_full_time'
            : item.scope && item.scope !== 'total_full_time'
              ? item.scope
              : 'other'
        return { maxMonths: months, scope }
      }),
      () => {
        returnFocus.current = id
        setEditingId(null)
      },
    )
  }

  function remove(id: string) {
    send(conditions.filter((item) => item.id !== id).map(normalizeExperience))
  }

  function summary(item: NonNullable<Job['experienceCaps']>[number]): string {
    const years = Math.floor(item.maxMonths / 12)
    const months = item.maxMonths % 12
    return t('match.condition.experience', {
      duration: t('match.profile.experience', { years, months }),
    })
  }

  function scopeSelect(value: ExperienceScopeChoice, onChange: (next: ExperienceScopeChoice) => void) {
    return (
      <select
        className="select"
        aria-label={t('job.experience.scope')}
        value={value}
        onChange={(event) => onChange(event.target.value as ExperienceScopeChoice)}
      >
        <option value="total_full_time">{t('job.experience.scope.total_full_time')}</option>
        <option value="other">{t('job.experience.scope.other')}</option>
      </select>
    )
  }

  return (
    <>
      <div className="card-head">
        <h2>{t('job.experience.title')}</h2>
      </div>
      <div style={{ padding: 16, display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 12 }}>
        {error ? <ErrorNotice problem={error} /> : null}
        {conditions.length === 0 ? <p className="muted">{t('job.experience.empty')}</p> : null}
        <ul className="req-list">
          {conditions.map((item) => (
            <li className="req-item" key={item.id}>
              {editingId === item.id ? (
                <div className="req-add">
                  <input
                    className="input"
                    type="number"
                    min={0}
                    aria-label={t('job.experience.maxMonths')}
                    value={editMonths}
                    onChange={(event) => setEditMonths(event.target.value)}
                  />
                  {scopeSelect(editScope, setEditScope)}
                  <button
                    type="button"
                    className="btn btn-sm btn-primary"
                    disabled={patch.isPending}
                    onClick={() => save(item.id)}
                  >
                    {t('job.experience.save')}
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm"
                    disabled={patch.isPending}
                    onClick={cancel}
                  >
                    {t('job.experience.cancel')}
                  </button>
                </div>
              ) : (
                <>
                  <span>{summary(item)}</span>
                  <div className="od-cluster">
                    <button
                      type="button"
                      className="btn btn-sm btn-ghost"
                      aria-label={t('job.experience.edit', { summary: summary(item) })}
                      ref={(button) => {
                        if (button && returnFocus.current === item.id) {
                          returnFocus.current = null
                          button.focus()
                        }
                      }}
                      disabled={patch.isPending}
                      onClick={() => startEdit(item)}
                    >
                      {t('job.field.editShort')}
                    </button>
                    <button
                      type="button"
                      className="icon-btn"
                      aria-label={t('job.experience.remove', { summary: summary(item) })}
                      disabled={patch.isPending}
                      onClick={() => remove(item.id)}
                    >
                      <CloseIcon />
                    </button>
                  </div>
                </>
              )}
            </li>
          ))}
        </ul>
        <PendingListReviews
          job={job}
          field="experienceCaps"
          renderForm={(suggestion) => (
            <ExperienceSuggestion
              key={suggestion.itemId}
              jobId={job.id}
              suggestion={suggestion}
              existing={conditions.map(normalizeExperience)}
            />
          )}
        />
        {editingId === null ? (
          <div className="req-add">
            <input
              className="input"
              type="number"
              min={0}
              aria-label={t('job.experience.maxMonths')}
              value={addMonths}
              onChange={(event) => setAddMonths(event.target.value)}
            />
            {scopeSelect(addScope, setAddScope)}
            <button type="button" className="btn btn-sm" disabled={patch.isPending} onClick={add}>
              {t('job.experience.add')}
            </button>
          </div>
        ) : null}
        {fieldError ? <span className="field-error">{fieldError}</span> : null}
      </div>
    </>
  )
}
