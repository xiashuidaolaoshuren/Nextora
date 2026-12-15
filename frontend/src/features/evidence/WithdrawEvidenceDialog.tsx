import { useEffect, useId, useRef } from 'react'
import { useT } from '../../i18n/useT'

// Withdrawal is final: the Item leaves matching and cannot be restored. Mounted only while open.
export function WithdrawEvidenceDialog({ onConfirm, onClose }: { onConfirm: () => void; onClose: () => void }) {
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
          <h2 id={titleId}>{t('evidence.withdraw.title')}</h2>
          <p>{t('evidence.withdraw.body')}</p>
        </div>
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('evidence.action.cancel')}
        </button>
        <button
          type="button"
          className="btn btn-danger-solid"
          onClick={() => {
            onConfirm()
            onClose()
          }}
        >
          {t('evidence.action.withdraw')}
        </button>
      </div>
    </dialog>
  )
}
