import type { ReactNode } from 'react'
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
