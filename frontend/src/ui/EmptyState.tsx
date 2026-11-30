import type { ReactNode } from 'react'
import type { MessageId } from '../i18n/messages'
import { useT } from '../i18n/useT'
import { HelpIcon } from './icons'

export function EmptyState({
  titleId,
  descriptionId,
  children,
}: {
  titleId: MessageId
  descriptionId: MessageId
  children?: ReactNode
}) {
  const t = useT()
  return (
    <div className="empty">
      <div className="empty-icon">
        <HelpIcon />
      </div>
      <h3>{t(titleId)}</h3>
      <p>{t(descriptionId)}</p>
      {children}
    </div>
  )
}
