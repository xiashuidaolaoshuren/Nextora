import { useEffect, useId, useRef, useState } from 'react'
import type { ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useWorkspace } from '../workspace/useWorkspace'
import { type RefreshAttempt, useRefreshFit } from './useRefreshFit'

// Each state words and styles the same action for its context. All of them run the same confirmed refresh.
export type FitRefreshVariant = 'check' | 'stale' | 'retry' | 'current'

const VARIANT: Record<FitRefreshVariant, { open: MessageId; openGeneric: MessageId; className: string }> = {
  check: { open: 'fit.refresh.open', openGeneric: 'fit.refresh.openGeneric', className: 'btn btn-primary' },
  stale: { open: 'fit.refresh.refreshOpen', openGeneric: 'fit.refresh.refreshOpenGeneric', className: 'btn btn-primary' },
  retry: { open: 'fit.refresh.retryOpen', openGeneric: 'fit.refresh.retryOpenGeneric', className: 'btn' },
  current: { open: 'fit.refresh.refreshOpen', openGeneric: 'fit.refresh.refreshOpenGeneric', className: 'btn btn-sm' },
}

// The explicit model action for one Job's evidence fit. Showing it sends nothing; only the confirmed Send does.
export function FitRefresh({ jobId, variant = 'check' }: { jobId: string; variant?: FitRefreshVariant }) {
  const copy = VARIANT[variant]
  const t = useT()
  const workspace = useWorkspace()
  const vm = workspace.data
  const ready = vm?.model.kind === 'ready'
  const provider = vm?.model.kind === 'ready' ? vm.model.provider : undefined
  const model = vm?.modelName ?? ''
  const [open, setOpen] = useState(false)
  // An error before any recorded result reuses the attempt; a recorded failure starts a fresh one on the next refresh.
  const attempt = useRef<RefreshAttempt | null>(null)
  const refresh = useRefreshFit(
    jobId,
    { provider: provider ?? '', model, disclosureVersion: vm?.disclosureVersion ?? 0 },
    attempt,
  )

  return (
    <div className="model-action" data-job-id={jobId}>
      <button type="button" className={copy.className} disabled={!ready || refresh.isPending} onClick={() => setOpen(true)}>
        {provider ? t(copy.open, { provider }) : t(copy.openGeneric)}
      </button>
      {ready ? <p className="disclosure">{t('fit.refresh.disclosure', { provider: provider ?? '', model })}</p> : null}
      {vm && !ready ? <p className="off-reason">{t('fit.refresh.off')}</p> : null}
      {refresh.isError ? <RefreshError problem={refresh.error as ProblemBody} /> : null}
      {open && ready ? (
        <FitRefreshDialog
          provider={provider ?? ''}
          model={model}
          onSend={() => {
            setOpen(false)
            refresh.mutate()
          }}
          onClose={() => setOpen(false)}
        />
      ) : null}
    </div>
  )
}

// Mounted only while open. It says what goes where before anything is sent.
function FitRefreshDialog({
  provider,
  model,
  onSend,
  onClose,
}: {
  provider: string
  model: string
  onSend: () => void
  onClose: () => void
}) {
  const t = useT()
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()

  // The dialog is unmounted on close, so the browser does not restore focus. The opener is read at first render,
  // before the modal makes the page behind it inert, and focused again on unmount if it is still in the page.
  const opener = useRef(document.activeElement)
  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) {
      dialog.showModal()
    }
    const restore = opener.current
    return () => {
      if (restore instanceof HTMLElement && restore.isConnected) {
        restore.focus()
      }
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
          <h2 id={titleId}>{t('fit.refresh.dialogTitle')}</h2>
          <p>{t('fit.refresh.disclosure', { provider, model })}</p>
        </div>
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('fit.refresh.cancel')}
        </button>
        <button type="button" className="btn btn-primary" onClick={onSend}>
          {t('fit.refresh.send', { provider })}
        </button>
      </div>
    </dialog>
  )
}

// Conflicts have their own explanation. Anything else uses the shared notice for the code.
const CONFLICT_IDS: Record<string, MessageId> = {
  FIT_INPUTS_CHANGED: 'fit.error.inputsChanged',
  FIT_SUPERSEDED: 'fit.error.superseded',
}

function RefreshError({ problem }: { problem: ProblemBody }) {
  const t = useT()
  const conflict = problem.code ? CONFLICT_IDS[problem.code] : undefined
  if (conflict) {
    return (
      <div role="alert" className="banner b-unknown">
        <p>{t(conflict)}</p>
      </div>
    )
  }
  return <ErrorNotice problem={problem} />
}
