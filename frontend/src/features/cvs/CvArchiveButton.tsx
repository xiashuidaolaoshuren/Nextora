import { useT } from '../../i18n/useT'
import { useUpdateCv } from './cvMutations'
import { ArchiveIcon, UndoIcon } from '../../ui/icons'

// Archive keeps a version out of the way and is the default removal action. It is separate from permanent delete.
export function CvArchiveButton({ cvVersionId, archived }: { cvVersionId: string; archived: boolean }) {
  const t = useT()
  const update = useUpdateCv(cvVersionId)
  return (
    <button
      type="button"
      className="btn btn-ghost btn-sm"
      disabled={update.isPending}
      onClick={() => update.mutate({ archived: !archived })}
    >
      {archived ? <UndoIcon /> : <ArchiveIcon />}
      {archived ? t('cvs.action.restore') : t('cvs.action.archive')}
    </button>
  )
}
