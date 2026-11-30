import { useIntl } from 'react-intl'
import { useT } from '../../i18n/useT'
import { deadlineHint, formatDate, todayInHongKong } from '../common/dates'

// A deadline as a date plus a words hint. Overdue and soon are marked by their words and their shape, never by colour alone.
export function DeadlineCell({ deadline }: { deadline: string | null }) {
  const t = useT()
  const { locale } = useIntl()
  if (!deadline) {
    return <>{t('applications.deadline.none')}</>
  }
  const hint = deadlineHint(deadline, todayInHongKong(new Date()))
  let hintText: string | null = null
  if (hint.kind === 'overdue') {
    hintText = t('applications.deadline.overdue', { days: hint.days })
  } else if (hint.kind === 'soon' && hint.days === 0) {
    hintText = t('applications.deadline.today')
  } else if (hint.kind === 'soon' && hint.days === 1) {
    hintText = t('applications.deadline.tomorrow')
  } else if (hint.kind === 'soon' || hint.kind === 'later') {
    hintText = t('applications.deadline.inDays', { days: hint.days })
  }
  return (
    <span className={`deadline ${hint.kind}`}>
      <span className="od-nowrap">{formatDate(deadline, locale)}</span>
      {hintText ? <span className="deadline-hint">{hintText}</span> : null}
    </span>
  )
}
