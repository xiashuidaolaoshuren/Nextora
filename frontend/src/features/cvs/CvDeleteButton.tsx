import { useState } from 'react'
import { useT } from '../../i18n/useT'
import { DeleteCvDialog } from './DeleteCvDialog'
import { TrashIcon } from '../../ui/icons'

// Permanent deletion is separate from archive. The dialog opens only on this explicit action.
export function CvDeleteButton({ cvVersionId, name }: { cvVersionId: string; name: string }) {
  const t = useT()
  const [open, setOpen] = useState(false)
  return (
    <>
      <button type="button" className="btn btn-danger btn-sm" onClick={() => setOpen(true)}>
        <TrashIcon />
        {t('cvs.delete.open')}
      </button>
      {open ? <DeleteCvDialog cvVersionId={cvVersionId} name={name} onClose={() => setOpen(false)} /> : null}
    </>
  )
}
