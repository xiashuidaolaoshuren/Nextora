import type { ApplicationEvent } from './applicationVm'
import { toEventVm } from './applicationVm'
import { useT } from '../../i18n/useT'
import { useIntl } from 'react-intl'
import { formatTimestamp } from '../common/dates'

// Append-only: events are shown newest first and cannot be edited here. The creation time is shown last
// as a start marker, because creation writes no event.
// Every attempt starts as Saved.
export function ApplicationHistory({ events, startedAt }: { events: ApplicationEvent[]; startedAt: string }) {
  const t = useT()
  const { locale } = useIntl()
  const entries = events.map(toEventVm).slice().reverse()

  return (
    <ol className="timeline" aria-label={t('applications.sheet.history')}>
      {entries.map((entry) => (
        <li key={entry.id} className="tl-item">
          <span className="tl-dot" aria-hidden="true" />
          <div className="tl-main">
            <span className="tl-change">
              {t('applications.history.change', { from: t(entry.fromLabelId), to: t(entry.toLabelId) })}
            </span>
            <span className="tl-time">{formatTimestamp(entry.occurredAt, locale)}</span>
            {entry.note ? <span className="tl-note">{entry.note}</span> : null}
          </div>
        </li>
      ))}
      <li className="tl-item">
        <span className="tl-dot" aria-hidden="true" />
        <div className="tl-main">
          <span className="tl-change">
            {t('applications.history.started', { status: t('applications.status.saved') })}
          </span>
          <span className="tl-time">{formatTimestamp(startedAt, locale)}</span>
        </div>
      </li>
    </ol>
  )
}
