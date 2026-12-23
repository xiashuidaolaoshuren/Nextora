import { useEffect, useId, useRef, useState } from 'react'
import { useT } from '../../i18n/useT'
import type { ProblemBody } from '../../api/problem'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import { useDeleteWorkspace } from './useDeleteWorkspace'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export const DELETE_WORD = 'DELETE'

// Mounted only while open. It states what is removed and what local deletion cannot reach, and requires the typed word.
export function WorkspaceDeleteDialog({ onClose }: { onClose: () => void }) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const inputId = useId()
  const [typed, setTyped] = useState('')
  const remove = useDeleteWorkspace()

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
  }, [])

  const canConfirm = typed === DELETE_WORD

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
          <h2 id={titleId}>{t('settings.deleteAll.title')}</h2>
          <p className="muted small">{t('settings.deleteAll.subtitle')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('settings.action.close')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      <div className="dlg-body">
        <ul className="consequences">
          <li>{t('settings.deleteAll.consequence.records')}</li>
          <li>{t('settings.deleteAll.consequence.files')}</li>
          <li>{t('settings.deleteAll.limit.exports')}</li>
          <li>{t('settings.deleteAll.limit.provider')}</li>
        </ul>
        <div className="field">
          <label htmlFor={inputId}>{t('settings.deleteAll.typeWord')}</label>
          <input id={inputId} className="input" value={typed} onChange={(event) => setTyped(event.target.value)} />
        </div>
        {remove.isError ? <ErrorNotice problem={problemOf(remove.error)} /> : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('settings.action.cancel')}
        </button>
        <button
          type="button"
          className="btn btn-danger-solid"
          disabled={!canConfirm || remove.isPending}
          onClick={() => remove.mutate(undefined, { onSuccess: onClose })}
        >
          {t('settings.deleteAll.confirm')}
        </button>
      </div>
    </dialog>
  )
}
