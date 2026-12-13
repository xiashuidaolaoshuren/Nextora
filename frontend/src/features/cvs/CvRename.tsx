import { useId, useState } from 'react'
import { useT } from '../../i18n/useT'
import { useUpdateCv } from './cvMutations'
import { PencilIcon } from '../../ui/icons'

// Inline rename. Saving sends only the label; an empty value clears it.
// The draft starts from the stored label only, so saving an unchanged unlabeled CV keeps it unlabeled.
export function CvRename({ cvVersionId, currentLabel }: { cvVersionId: string; currentLabel: string }) {
  const t = useT()
  const inputId = useId()
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(currentLabel)
  const update = useUpdateCv(cvVersionId)

  if (!editing) {
    return (
      <button
        type="button"
        className="btn btn-ghost btn-sm"
        onClick={() => {
          setDraft(currentLabel)
          setEditing(true)
        }}
      >
        <PencilIcon />
        {t('cvs.action.rename')}
      </button>
    )
  }

  return (
    <form
      className="cv-rename"
      onSubmit={(event) => {
        event.preventDefault()
        const label = draft.trim()
        update.mutate({ label: label === '' ? null : label }, { onSettled: () => setEditing(false) })
      }}
    >
      <label htmlFor={inputId} className="sr-only">
        {t('cvs.rename.label')}
      </label>
      <input id={inputId} className="input" value={draft} onChange={(event) => setDraft(event.target.value)} />
      <button type="submit" className="btn btn-primary btn-sm">
        {t('cvs.action.save')}
      </button>
      <button type="button" className="btn btn-ghost btn-sm" onClick={() => setEditing(false)}>
        {t('cvs.action.cancel')}
      </button>
    </form>
  )
}
