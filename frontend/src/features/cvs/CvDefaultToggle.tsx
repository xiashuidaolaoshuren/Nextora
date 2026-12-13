import { useT } from '../../i18n/useT'
import { useSetDefaultCv } from './cvMutations'

// Archived versions cannot be the default, so the toggle is disabled for them.
export function CvDefaultToggle({
  cvVersionId,
  isDefault,
  archived,
}: {
  cvVersionId: string
  isDefault: boolean
  archived: boolean
}) {
  const t = useT()
  const setDefault = useSetDefaultCv()
  return (
    <button
      type="button"
      className="btn btn-ghost btn-sm"
      aria-pressed={isDefault}
      disabled={archived || setDefault.isPending}
      onClick={() => setDefault.mutate(isDefault ? null : cvVersionId)}
    >
      {isDefault ? t('cvs.action.removeDefault') : t('cvs.action.makeDefault')}
    </button>
  )
}
