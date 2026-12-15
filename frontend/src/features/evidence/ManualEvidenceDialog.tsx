import { useEffect, useId, useRef, useState } from 'react'
import type { ProblemBody } from '../../api/problem'
import { fieldErrorMessageId } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import { KINDS, KIND_TITLE, type EvidenceKind } from './evidenceVm'
import { useCreateEvidence, type CreateEvidenceBody } from './evidenceMutations'

type Form = {
  kind: EvidenceKind
  title: string
  description: string
  organization: string
  startDate: string
  endDate: string
}

const EMPTY_FORM: Form = {
  kind: 'experience',
  title: '',
  description: '',
  organization: '',
  startDate: '',
  endDate: '',
}

// Blank optional fields are left out of the body, so the server keeps them unset.
function bodyFrom(form: Form): CreateEvidenceBody {
  const body: CreateEvidenceBody = {
    kind: form.kind,
    title: form.title.trim(),
    description: form.description.trim(),
  }
  const organization = form.organization.trim()
  const startDate = form.startDate.trim()
  const endDate = form.endDate.trim()
  if (organization) {
    body.organization = organization
  }
  if (startDate) {
    body.startDate = startDate
  }
  if (endDate) {
    body.endDate = endDate
  }
  return body
}

// Mounted only while open. Saving sends one request and never a grant or a model call.
export function ManualEvidenceDialog({ onClose }: { onClose: () => void }) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const create = useCreateEvidence()
  const [form, setForm] = useState<Form>(EMPTY_FORM)
  const ids = {
    kind: useId(),
    title: useId(),
    description: useId(),
    organization: useId(),
    startDate: useId(),
    endDate: useId(),
  }

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
  }, [])

  const problem = create.error as ProblemBody | null
  const fieldError = (name: string) => problem?.errors?.find((error) => error.field === name)

  function update(field: keyof Form, value: string) {
    setForm((current) => ({ ...current, [field]: value }))
  }

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id={titleId}>{t('evidence.add.title')}</h2>
          <p className="muted small">{t('evidence.add.subtitle')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('evidence.action.cancel')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      <div className="dlg-body">
        <div className="field">
          <label htmlFor={ids.kind}>{t('evidence.field.kind')}</label>
          <select
            id={ids.kind}
            className="select"
            value={form.kind}
            onChange={(event) => update('kind', event.target.value)}
          >
            {KINDS.map((kind) => (
              <option key={kind} value={kind}>
                {t(KIND_TITLE[kind])}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor={ids.title}>{t('evidence.field.title')}</label>
          <input id={ids.title} className="input" value={form.title} onChange={(event) => update('title', event.target.value)} />
          {fieldError('title') ? <p className="muted small">{t(fieldErrorMessageId(fieldError('title')?.code))}</p> : null}
        </div>
        <div className="field">
          <label htmlFor={ids.description}>{t('evidence.field.description')}</label>
          <textarea
            id={ids.description}
            className="textarea"
            value={form.description}
            onChange={(event) => update('description', event.target.value)}
          />
          {fieldError('description') ? (
            <p className="muted small">{t(fieldErrorMessageId(fieldError('description')?.code))}</p>
          ) : null}
        </div>
        <div className="field">
          <label htmlFor={ids.organization}>{t('evidence.field.organization')}</label>
          <input
            id={ids.organization}
            className="input"
            value={form.organization}
            onChange={(event) => update('organization', event.target.value)}
          />
        </div>
        <div className="field">
          <label htmlFor={ids.startDate}>{t('evidence.field.startDate')}</label>
          <input
            id={ids.startDate}
            className="input"
            value={form.startDate}
            onChange={(event) => update('startDate', event.target.value)}
          />
          <p className="muted small">{t('evidence.field.dateHelp')}</p>
          {fieldError('startDate') ? (
            <p className="muted small">{t(fieldErrorMessageId(fieldError('startDate')?.code))}</p>
          ) : null}
        </div>
        <div className="field">
          <label htmlFor={ids.endDate}>{t('evidence.field.endDate')}</label>
          <input id={ids.endDate} className="input" value={form.endDate} onChange={(event) => update('endDate', event.target.value)} />
          {fieldError('endDate') ? <p className="muted small">{t(fieldErrorMessageId(fieldError('endDate')?.code))}</p> : null}
        </div>
        {create.isError ? <ErrorNotice problem={problem} /> : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('evidence.action.cancel')}
        </button>
        <button
          type="button"
          className="btn btn-primary"
          disabled={create.isPending}
          onClick={() => create.mutate(bodyFrom(form), { onSuccess: onClose })}
        >
          {t('evidence.add.save')}
        </button>
      </div>
    </dialog>
  )
}
