import { useT } from '../../i18n/useT'
import { pinLabel } from './cvVm'
import { useCvVersions } from './useCvVersions'

// The name of an Application's pinned CV. A deleting or deleted pin shows only its marker, never a label.
export function SubmittedCvName({ cvVersionId }: { cvVersionId: string }) {
  const t = useT()
  const cvs = useCvVersions()
  const label = pinLabel(cvVersionId, cvs.data)
  switch (label.kind) {
    case 'named':
      return <>{label.name}</>
    case 'pending':
      return <>{t('cvs.pending.title')}</>
    case 'deleted':
      return <>{t('cvs.deleted.title')}</>
    case 'unknown':
    case 'loading':
      return <>{t('applications.loading')}</>
  }
}
