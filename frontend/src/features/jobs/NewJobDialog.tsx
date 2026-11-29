import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../../api/client'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import { CloseIcon } from '../../ui/icons'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useT } from '../../i18n/useT'
import { useJobDraft, type JobDraft } from './JobDraftContext'
import { toJobRowVm, type JobSummary } from './jobVm'
import { JOBS_QUERY_KEY } from './useJobs'

type FieldKey = 'text' | 'title' | 'url'
type FieldErrors = Partial<Record<FieldKey, string>>

// Backend field names from a validation failure mapped onto the inputs they belong to.
const SERVER_FIELD_KEYS: Record<string, FieldKey> = {
  rawText: 'text',
  sourceUrl: 'url',
  'fields.title': 'title',
}

function manualFields(draft: JobDraft): Record<string, string> {
  const pairs: Array<[string, string]> = [
    ['title', draft.title],
    ['hiringCompany', draft.company],
    ['district', draft.district],
    ['deadline', draft.deadline],
    ['workMode', draft.workMode],
  ]
  return Object.fromEntries(pairs.filter(([, value]) => value.trim() !== ''))
}

export function NewJobDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const t = useT()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const ref = useRef<HTMLDialogElement>(null)
  const { draft, setDraft, clearDraft } = useJobDraft()
  const [duplicates, setDuplicates] = useState<JobSummary[]>([])
  const [restored, setRestored] = useState(false)
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})
  const [formError, setFormError] = useState<ProblemBody | null>(null)

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) {
      return
    }
    if (open && !dialog.open) {
      setRestored(draft.text !== '' || draft.url !== '' || draft.title !== '')
      dialog.showModal()
    } else if (!open && dialog.open) {
      dialog.close()
    }
    // The draft is read when the dialog opens; later edits must not re-trigger the restored notice.
  }, [open])

  function update(patch: Partial<JobDraft>) {
    setDraft({ ...draft, ...patch })
  }

  function mapServerErrors(problem: ProblemBody): FieldErrors {
    const mapped: FieldErrors = {}
    for (const error of problem.errors ?? []) {
      const key = error.field ? SERVER_FIELD_KEYS[error.field] : undefined
      if (key) {
        mapped[key] = t(fieldErrorMessageId(error.code))
      }
    }
    return mapped
  }

  // Duplicates warn but never block: the Job is created only after the Candidate chooses to save anyway.
  async function save(skipDuplicateCheck: boolean) {
    const manual = draft.mode === 'manual'
    const local: FieldErrors = {}
    if (!manual && draft.text.trim() === '') {
      local.text = t(fieldErrorMessageId('BLANK'))
    }
    // A manual Job needs at least one filled-in detail; the title itself is optional.
    if (manual && Object.keys(manualFields(draft)).length === 0) {
      local.title = t('jobs.new.manual.needOne')
    }
    setFormError(null)
    setFieldErrors(local)
    if (Object.keys(local).length > 0) {
      return
    }
    if (!manual && !skipDuplicateCheck) {
      const check = await api.POST('/jobs/duplicate-check', { body: { rawText: draft.text } })
      if (check.error || !check.data) {
        return
      }
      if (check.data.duplicates.length > 0) {
        setDuplicates(check.data.duplicates)
        return
      }
    }
    const sourceUrl = draft.url.trim() === '' ? undefined : draft.url
    const created = await api.POST('/jobs', {
      body: manual
        ? { fields: manualFields(draft), sourceUrl }
        : { rawText: draft.text, sourceUrl },
    })
    if (created.error || !created.data) {
      const problem = (created.error ?? null) as ProblemBody | null
      const mapped = problem ? mapServerErrors(problem) : {}
      if (Object.keys(mapped).length > 0) {
        setFieldErrors(mapped)
      } else {
        setFormError(problem)
      }
      return
    }
    clearDraft()
    setDuplicates([])
    await queryClient.invalidateQueries({ queryKey: JOBS_QUERY_KEY })
    onClose()
    navigate(`/jobs/${created.data.job.id}`)
  }

  function openExisting(job: JobSummary) {
    // Leaving the dialog keeps the draft in memory so the Candidate can return to it.
    onClose()
    navigate(`/jobs/${job.id}`)
  }

  const firstDuplicate = duplicates[0] ?? null
  const firstDuplicateVm = firstDuplicate ? toJobRowVm(firstDuplicate) : null
  const manual = draft.mode === 'manual'

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby="new-job-title"
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id="new-job-title">{t('jobs.new.title')}</h2>
          <p>{t('jobs.new.description')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('jobs.new.close')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      <div className="dlg-body">
        {restored ? (
          <div className="od-row">
            <p className="help" role="status">
              {t('jobs.new.draft.restored')}
            </p>
            <button
              type="button"
              className="btn btn-sm btn-ghost"
              onClick={() => {
                clearDraft()
                setDuplicates([])
                setFieldErrors({})
                setFormError(null)
                setRestored(false)
              }}
            >
              {t('jobs.new.draft.discard')}
            </button>
          </div>
        ) : null}
        <div className="segmented" role="group" aria-label={t('jobs.new.mode.label')} style={{ justifySelf: 'start' }}>
          <button
            type="button"
            aria-pressed={!manual}
            onClick={() => update({ mode: 'paste' })}
          >
            {t('jobs.new.mode.paste')}
          </button>
          <button
            type="button"
            aria-pressed={manual}
            onClick={() => update({ mode: 'manual' })}
          >
            {t('jobs.new.mode.manual')}
          </button>
        </div>
        {manual ? (
          <>
            <div className="field">
              <label htmlFor="nj-title">
                {t('jobs.new.manual.title')}
              </label>
              <input
                id="nj-title"
                className="input"
                type="text"
                aria-invalid={fieldErrors.title ? 'true' : undefined}
                value={draft.title}
                onChange={(event) => update({ title: event.target.value })}
              />
              {fieldErrors.title ? <span className="field-error">{fieldErrors.title}</span> : null}
            </div>
            <div className="od-grid" style={{ ['--od-cols' as string]: 2 }}>
              <div className="field">
                <label htmlFor="nj-company">{t('jobs.new.manual.company')}</label>
                <input
                  id="nj-company"
                  className="input"
                  type="text"
                  value={draft.company}
                  onChange={(event) => update({ company: event.target.value })}
                />
              </div>
              <div className="field">
                <label htmlFor="nj-district">{t('jobs.new.manual.district')}</label>
                <input
                  id="nj-district"
                  className="input"
                  type="text"
                  value={draft.district}
                  onChange={(event) => update({ district: event.target.value })}
                />
              </div>
              <div className="field">
                <label htmlFor="nj-deadline">{t('jobs.new.manual.deadline')}</label>
                <input
                  id="nj-deadline"
                  className="input"
                  type="date"
                  value={draft.deadline}
                  onChange={(event) => update({ deadline: event.target.value })}
                />
              </div>
              <div className="field">
                <label htmlFor="nj-mode">{t('jobs.new.manual.workMode')}</label>
                <select
                  id="nj-mode"
                  className="select"
                  value={draft.workMode}
                  onChange={(event) => update({ workMode: event.target.value })}
                >
                  <option value="">{t('jobs.new.manual.workMode.notSet')}</option>
                  <option value="onsite">{t('jobs.new.manual.workMode.onsite')}</option>
                  <option value="hybrid">{t('jobs.new.manual.workMode.hybrid')}</option>
                  <option value="remote">{t('jobs.new.manual.workMode.remote')}</option>
                </select>
              </div>
            </div>
          </>
        ) : (
          <div className="field">
            <label htmlFor="nj-text">
              {t('jobs.new.text.label')} <span className="req">{t('jobs.new.required')}</span>
            </label>
            <textarea
              id="nj-text"
              className="textarea"
              placeholder={t('jobs.new.text.placeholder')}
              aria-invalid={fieldErrors.text ? 'true' : undefined}
              value={draft.text}
              onChange={(event) => {
                update({ text: event.target.value })
                setDuplicates([])
              }}
            />
            {fieldErrors.text ? (
              <span className="field-error">{fieldErrors.text}</span>
            ) : (
              <span className="help">{t('jobs.new.text.help')}</span>
            )}
          </div>
        )}
        <div className="field">
          <label htmlFor="nj-url">{t('jobs.new.url.label')}</label>
          <input
            id="nj-url"
            className="input"
            type="url"
            placeholder={t('jobs.new.url.placeholder')}
            aria-invalid={fieldErrors.url ? 'true' : undefined}
            value={draft.url}
            onChange={(event) => update({ url: event.target.value })}
          />
          {fieldErrors.url ? (
            <span className="field-error">{fieldErrors.url}</span>
          ) : (
            <span className="help">{t('jobs.new.url.help')}</span>
          )}
        </div>
        {formError ? <ErrorNotice problem={formError} /> : null}
        {firstDuplicate && firstDuplicateVm ? (
          <div className="dup-warn" role="alert">
            <p>
              <strong>
                {t('jobs.new.duplicate.message', {
                  title:
                    firstDuplicateVm.title.kind === 'untitled'
                      ? t('jobs.untitled')
                      : firstDuplicateVm.title.value,
                })}
              </strong>
            </p>
            <div className="od-row">
              <button type="button" className="btn btn-sm" onClick={() => openExisting(firstDuplicate)}>
                {t('jobs.new.duplicate.open')}
              </button>
              <button
                type="button"
                className="btn btn-sm btn-ghost"
                onClick={() => void save(true)}
              >
                {t('jobs.new.duplicate.saveAnyway')}
              </button>
            </div>
          </div>
        ) : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('jobs.new.cancel')}
        </button>
        <button type="button" className="btn btn-primary" onClick={() => void save(false)}>
          {t('jobs.new.save')}
        </button>
      </div>
    </dialog>
  )
}
