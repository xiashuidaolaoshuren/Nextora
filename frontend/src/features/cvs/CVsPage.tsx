import { PageHead } from '../../ui/PageHead'
import { EmptyState } from '../../ui/EmptyState'
import { useT } from '../../i18n/useT'
import { CvRow } from './CvRow'
import { CvUpload } from './CvUpload'
import { useCvVersions } from './useCvVersions'

export function CVsPage() {
  const t = useT()
  const cvs = useCvVersions()
  const list = cvs.data ?? []

  return (
    <div className="page">
      <PageHead titleId="cvs.title" descriptionId="cvs.description" />
      <CvUpload />
      {cvs.isSuccess && list.length === 0 ? (
        <EmptyState titleId="cvs.empty.title" descriptionId="cvs.empty.description" />
      ) : null}
      <div className="cv-list" aria-label={t('cvs.list.label')}>
        {list.map((cv) => (
          <CvRow key={cv.id} cv={cv} />
        ))}
      </div>
    </div>
  )
}
