import { useEffect, useRef, useState, type ReactNode } from 'react'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { PendingSuggestion } from './PendingListReviews'
import { useSuggestion } from './suggestionContext'
import { useJobPatch, type PatchJobBody } from './useJobPatch'

// The add form for one suggestion. `build` returns the list change to save, or the message that stops it.
export function SuggestionForm({
  jobId,
  suggestion,
  build,
  children,
}: {
  jobId: string
  suggestion: PendingSuggestion
  build: (quote: string | undefined) => PatchJobBody | string
  children: ReactNode
}) {
  const t = useT()
  const shared = useSuggestion()
  const patch = useJobPatch(jobId)
  const [fieldError, setFieldError] = useState<string | null>(null)
  const form = useRef<HTMLDivElement>(null)
  const openCount = shared?.openCount

  useEffect(() => {
    form.current?.querySelector<HTMLElement>('input, select')?.focus()
  }, [openCount])

  function submit() {
    // Only a quote found in the original text is saved with the condition.
    const quote = suggestion.quoteStatus === 'verified' ? (suggestion.quote ?? undefined) : undefined
    const built = build(quote)
    if (typeof built === 'string') {
      setFieldError(built)
      return
    }
    setFieldError(null)
    // One request: the new row and the dismissal succeed or fail together.
    patch.mutate({ ...built, dismissReviewIds: [suggestion.itemId] }, { onSuccess: shared?.close })
  }

  return (
    <div className="suggestion-form" role="group" aria-label={t('job.suggestion.formLabel')} ref={form}>
      {children}
      {fieldError ? <span className="field-error">{fieldError}</span> : null}
      {patch.isError ? <ErrorNotice problem={patch.error as unknown as ProblemBody} /> : null}
      <div className="od-cluster">
        <button type="button" className="btn btn-sm btn-primary" disabled={patch.isPending} onClick={submit}>
          {t('job.suggestion.add')}
        </button>
        <button type="button" className="btn btn-sm" disabled={patch.isPending} onClick={shared?.cancel}>
          {t('job.suggestion.cancel')}
        </button>
      </div>
    </div>
  )
}
