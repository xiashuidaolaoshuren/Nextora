import { useEffect, useId, useRef } from 'react'
import { useT } from '../../i18n/useT'

// Mounted only while open. It says what goes where before anything is sent; only Send starts the action.
export function ExtractJobDialog({
  provider,
  model,
  onSend,
  onClose,
}: {
  provider: string
  model: string
  onSend: () => void
  onClose: () => void
}) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
  }, [])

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
          <h2 id={titleId}>{t('job.extract.dialogTitle')}</h2>
          <p>{t('job.extract.disclosure', { provider, model })}</p>
        </div>
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('job.extract.cancel')}
        </button>
        <button type="button" className="btn btn-primary" onClick={onSend}>
          {t('job.extract.send', { provider })}
        </button>
      </div>
    </dialog>
  )
}
