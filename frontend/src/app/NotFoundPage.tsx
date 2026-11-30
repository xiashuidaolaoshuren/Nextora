import { Link } from 'react-router-dom'
import { useT } from '../i18n/useT'
import { PageHead } from '../ui/PageHead'

export function NotFoundPage() {
  const t = useT()
  return (
    <div className="page centered">
      <PageHead titleId="notFound.title" descriptionId="notFound.description" />
      <Link className="btn btn-primary" to="/">
        {t('notFound.backToJobs')}
      </Link>
    </div>
  )
}
