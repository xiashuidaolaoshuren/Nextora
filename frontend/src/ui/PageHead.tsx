import { useEffect, type ReactNode } from 'react'
import type { MessageId } from '../i18n/messages'
import { useT } from '../i18n/useT'

export function PageHead({
  titleId,
  descriptionId,
  actions,
}: {
  titleId: MessageId
  descriptionId?: MessageId
  actions?: ReactNode
}) {
  const t = useT()
  const pageTitle = t(titleId)
  const brand = t('shell.brand')
  useEffect(() => {
    document.title = t('shell.documentTitle', { page: pageTitle, brand })
  }, [pageTitle, brand, t])
  return (
    <header className="page-head">
      <div>
        <h1 className="page-title">{t(titleId)}</h1>
        {descriptionId ? <p className="page-desc">{t(descriptionId)}</p> : null}
      </div>
      {actions ? <div className="page-actions">{actions}</div> : null}
    </header>
  )
}
