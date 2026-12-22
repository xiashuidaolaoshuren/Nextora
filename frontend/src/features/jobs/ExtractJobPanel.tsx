import { useRef, useState } from 'react'
import type { components } from '../../api/schema'
import type { ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { CloseIcon } from '../../ui/icons'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useWorkspace } from '../workspace/useWorkspace'
import { ExtractJobDialog } from './ExtractJobDialog'
import { useExtractJob, type ExtractAttempt } from './useExtractJob'

type Result = components['schemas']['JobExtractionResult']

// The explicit model action for one Job. Showing it sends nothing; only the confirmed action does.
export function ExtractJobPanel({ jobId }: { jobId: string }) {
  const t = useT()
  const workspace = useWorkspace()
  const vm = workspace.data
  const ready = vm?.model.kind === 'ready'
  const provider = vm?.model.kind === 'ready' ? vm.model.provider : undefined
  const [open, setOpen] = useState(false)
  const [result, setResult] = useState<Result | null>(null)
  // An error before any recorded result reuses the attempt; a recorded failure starts a fresh one on retry.
  const attempt = useRef<ExtractAttempt | null>(null)
  const extract = useExtractJob(
    jobId,
    { provider: provider ?? '', model: vm?.modelName ?? '', disclosureVersion: vm?.disclosureVersion ?? 0 },
    attempt,
  )

  function send() {
    setOpen(false)
    setResult(null)
    extract.mutate(undefined, { onSuccess: (data) => setResult(data ?? null) })
  }

  return (
    <div className="model-action" data-job-id={jobId}>
      <button
        type="button"
        className="btn"
        disabled={!ready || extract.isPending}
        onClick={() => setOpen(true)}
      >
        {provider ? t('job.extract.open', { provider }) : t('job.extract.openGeneric')}
      </button>
      {ready ? (
        <p className="disclosure">
          {t('job.extract.disclosure', { provider: provider ?? '', model: vm.modelName ?? '' })}
        </p>
      ) : null}
      {vm && !ready ? <p className="off-reason">{t('job.extract.off')}</p> : null}
      {extract.isPending ? (
        <div className="banner b-pending">
          <div>
            <p className="banner-title">{t('job.extract.pendingTitle')}</p>
            <p className="small">{t('job.extract.pendingBody')}</p>
          </div>
        </div>
      ) : null}
      {result && (result.disposition === 'failed' || result.disposition === 'interrupted') ? (
        <div className="banner b-unknown">
          <div className="od-fill">
            <p className="banner-title">{t('job.extract.failedTitle')}</p>
            <p className="small">{t(resultBody(result))}</p>
          </div>
          <button type="button" className="btn btn-sm" onClick={() => setOpen(true)}>
            {t('job.extract.retry')}
          </button>
          <button
            type="button"
            className="icon-btn"
            aria-label={t('job.extract.dismiss')}
            onClick={() => setResult(null)}
          >
            <CloseIcon />
          </button>
        </div>
      ) : null}
      {result && (result.disposition === 'completed' || result.disposition === 'discarded') ? (
        <p role="status">{t(resultMessage(result))}</p>
      ) : null}
      {extract.isError ? <ErrorNotice problem={extract.error as ProblemBody} /> : null}
      {open && vm && ready ? (
        <ExtractJobDialog
          provider={provider ?? ''}
          model={vm.modelName ?? ''}
          onSend={send}
          onClose={() => setOpen(false)}
        />
      ) : null}
    </div>
  )
}

// Each terminal disposition has its own words. Completed and discarded are final; failed and interrupted can be retried.
function resultMessage(result: Result): MessageId {
  if (result.disposition === 'completed') {
    return result.replayed ? 'job.extract.replayed' : 'job.extract.completed'
  }
  return 'job.extract.discarded'
}

function resultBody(result: Result): MessageId {
  return result.disposition === 'failed' ? 'job.extract.failed' : 'job.extract.interrupted'
}
