import { useT } from '../../i18n/useT'
import { useSuggestion } from './suggestionContext'

export function UseSuggestionButton({ reviewId, text }: { reviewId: string; text: string }) {
  const t = useT()
  const suggestion = useSuggestion()
  if (!suggestion) {
    return null
  }
  return (
    <button
      type="button"
      className="btn btn-sm"
      aria-label={t('job.review.useAria', { text })}
      onClick={(event) => suggestion.open(reviewId, event.currentTarget)}
    >
      {t('job.review.use')}
    </button>
  )
}
