import { useEffect, useId, useRef, useState } from 'react'
import type { components } from '../../api/schema'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import type { MessageId } from '../../i18n/messages'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useSuggestEvidence, type SuggestAttempt } from './useSuggestEvidence'

type Result = components['schemas']['EvidenceSuggestionResult']

// Each terminal disposition has its own words. Completed and discarded are final; failed and interrupted can be retried.
function resultMessage(result: Result): MessageId {
  if (result.disposition === 'completed') {
    return result.replayed ? 'cvs.suggest.replayed' : 'cvs.suggest.completed'
  }
  if (result.disposition === 'discarded') {
    return 'cvs.suggest.discarded'
  }
  return result.disposition === 'failed' ? 'cvs.suggest.failed' : 'cvs.suggest.interrupted'
}

// Mounted only while open. It says what goes where before anything is sent; only Send starts the action.
export function SuggestEvidenceDialog({
  cvVersionId,
  provider,
  model,
  disclosureVersion,
  onClose,
}: {
  cvVersionId: string
  provider: string
  model: string
  disclosureVersion: number
  onClose: () => void
}) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  // An error before any recorded result reuses the attempt's action id and token. A recorded failed or
  // interrupted result is terminal, so the next Send starts a fresh attempt.
  const attempt = useRef<SuggestAttempt | null>(null)
  const suggest = useSuggestEvidence(cvVersionId, { provider, model, disclosureVersion }, attempt)
  const [result, setResult] = useState<Result | null>(null)
  const final = result?.disposition === 'completed' || result?.disposition === 'discarded'

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
  }, [])

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id={titleId}>{t('cvs.suggest.title')}</h2>
          <p>{t('cvs.suggest.body', { provider, model })}</p>
        </div>
      </div>
      <div className="dlg-body">
        {result ? <p role="status">{t(resultMessage(result))}</p> : null}
        {suggest.isError ? <ErrorNotice problem={suggest.error as ProblemBody} /> : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('cvs.action.cancel')}
        </button>
        {final ? null : (
          <button
            type="button"
            className="btn btn-primary"
            disabled={suggest.isPending}
            onClick={() => suggest.mutate(undefined, { onSuccess: (data) => setResult(data ?? null) })}
          >
            {t('cvs.suggest.send')}
          </button>
        )}
      </div>
    </dialog>
  )
}
