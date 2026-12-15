import { useEffect, useRef, useState } from 'react'
import { useId } from 'react'
import type { ProblemBody } from '../../api/problem'
import { useApplications } from '../applications/useApplications'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import { useDeleteCv, type DeleteAttempt } from './cvMutations'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

// Mounted only while open. It explains what is lost, requires the typed name, and sends one approved DELETE.
export function DeleteCvDialog({
  cvVersionId,
  name,
  onClose,
}: {
  cvVersionId: string
  name: string
  onClose: () => void
}) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const inputId = useId()
  const [typed, setTyped] = useState('')
  const attempt = useRef<DeleteAttempt | null>(null)
  const remove = useDeleteCv(cvVersionId, attempt)
  const applications = useApplications()
  const pinned = (applications.data ?? []).filter((app) => app.submittedCvVersionId === cvVersionId).length

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
  }, [])

  const canConfirm = typed === name && !remove.isPending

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
          <h2 id={titleId}>{t('cvs.delete.title', { name })}</h2>
          <p className="muted small">{t('cvs.delete.subtitle')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('cvs.action.cancel')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      <div className="dlg-body">
        <ul className="consequences">
          <li>{t('cvs.delete.consequence.file')}</li>
          <li>{t('cvs.delete.consequence.evidence')}</li>
          <li>{t('cvs.delete.consequence.suggestions')}</li>
          <li>{t('cvs.delete.consequence.pinned', { count: pinned })}</li>
          <li>{t('cvs.delete.consequence.resume')}</li>
        </ul>
        <div className="field">
          <label htmlFor={inputId}>{t('cvs.delete.typeName')}</label>
          <input id={inputId} className="input" value={typed} onChange={(event) => setTyped(event.target.value)} />
        </div>
        {remove.isError ? <ErrorNotice problem={problemOf(remove.error)} /> : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('cvs.action.cancel')}
        </button>
        <button type="button" className="btn btn-danger-solid" disabled={!canConfirm} onClick={() => remove.mutate(undefined, { onSuccess: onClose })}>
          {t('cvs.delete.confirm')}
        </button>
      </div>
    </dialog>
  )
}
