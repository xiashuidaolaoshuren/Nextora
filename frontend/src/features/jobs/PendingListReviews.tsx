import { useState, type ReactNode } from 'react'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { Job } from './jobVm'
import { useSuggestion } from './suggestionContext'
import { useJobPatch } from './useJobPatch'
import { UseSuggestionButton } from './UseSuggestionButton'

export interface PendingSuggestion {
  itemId: string
  quote?: string | null
  quoteStatus?: string
}

function proposalText(proposal: unknown): string | null {
  if (typeof proposal === 'object' && proposal !== null) {
    const text = (proposal as { text?: unknown }).text
    if (typeof text === 'string' && text.trim() !== '') {
      return text
    }
  }
  return null
}

// Pending per-item suggestions for one condition list. They stay listed until dismissed one at a time.
export function PendingListReviews({
  job,
  field,
  renderForm,
}: {
  job: Job
  field: string
  // Lists that can turn a suggestion into an entry supply their add form.
  renderForm?: (suggestion: PendingSuggestion) => ReactNode
}) {
  const t = useT()
  const active = useSuggestion()?.activeId
  const patch = useJobPatch(job.id)
  const [error, setError] = useState<ProblemBody | null>(null)
  const pending = (job.reviews ?? []).flatMap((review) =>
    review.field === field && review.reviewState === 'needs_review' && review.itemId
      ? [{ review, itemId: review.itemId }]
      : [],
  )
  if (pending.length === 0) {
    return null
  }
  return (
    <div className="pending-reviews" role="group" aria-label={t('job.review.pendingHeading')}>
      <span className="mini-label">{t('job.review.pendingHeading')}</span>
      <ul className="pending-list">
        {pending.map(({ review, itemId }) => {
          const proposed = proposalText(review.proposal)
          const shown = review.quote ?? proposed ?? ''
          const statusId =
            review.quoteStatus === 'verified'
              ? 'job.review.verifiedNeedsReview'
              : review.quoteStatus === 'unverified'
                ? 'job.review.unverified'
                : 'job.review.noQuote'
          return (
            <li className="pending-item" key={itemId}>
              <div className="pending-text">
                <span>{review.quote ? t('job.review.quoted', { quote: review.quote }) : proposed}</span>
                <span className="muted small">{t(statusId)}</span>
              </div>
              {renderForm ? <UseSuggestionButton reviewId={itemId} text={shown} /> : null}
              <button
                type="button"
                className="btn btn-sm btn-ghost"
                disabled={patch.isPending}
                aria-label={t('job.review.dismissAria', { text: shown })}
                onClick={() => {
                  setError(null)
                  patch.mutate(
                    { dismissReviewIds: [itemId] },
                    { onError: (failure) => setError(failure as ProblemBody) },
                  )
                }}
              >
                {t('job.review.dismiss')}
              </button>
              {renderForm && active === itemId
                ? renderForm({ itemId, quote: review.quote, quoteStatus: review.quoteStatus })
                : null}
            </li>
          )
        })}
      </ul>
      {error ? <ErrorNotice problem={error} /> : null}
    </div>
  )
}
