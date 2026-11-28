import { useEffect, useRef } from 'react'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'

// Explicit approval before an Application is recorded as applied. Nothing is sent until Confirm.
export function ConfirmAppliedDialog({
  open,
  pending,
  error,
  onCancel,
  onConfirm,
}: {
  open: boolean
  pending: boolean
  error: ProblemBody | null
  onCancel: () => void
  onConfirm: () => void
}) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) {
      return
    }
    if (open && !dialog.open) {
      dialog.showModal()
    } else if (!open && dialog.open) {
      dialog.close()
    }
  }, [open])

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby="confirm-applied-title"
      onCancel={(event) => {
        event.preventDefault()
        onCancel()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id="confirm-applied-title">{t('applications.applied.title')}</h2>
          <p>{t('applications.applied.consequence')}</p>
        </div>
      </div>
      {error ? (
        <div className="dlg-body">
          <ErrorNotice problem={error} />
        </div>
      ) : null}
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onCancel}>
          {t('applications.applied.cancel')}
        </button>
        <button type="button" className="btn btn-primary" disabled={pending} onClick={onConfirm}>
          {t('applications.applied.confirm')}
        </button>
      </div>
    </dialog>
  )
}
