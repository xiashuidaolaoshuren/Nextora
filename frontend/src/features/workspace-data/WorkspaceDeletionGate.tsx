import { useEffect, useRef, type ReactNode } from 'react'
import { useT } from '../../i18n/useT'
import { PageHead } from '../../ui/PageHead'
import { useWorkspaceDeletion } from './useWorkspaceDeletion'

// A full reload drops every cached query, the Job draft and all component state.
export function resetBrowser() {
  window.location.replace('/')
}

// While a deletion is pending the whole workspace is replaced by a status screen, so no page can read or write it.
// The server decides: a reload, a second tab or a lost response all recover from the same status.
// If status is unknown (no answer yet), the app renders normally; the backend still refuses access while pending.
export function WorkspaceDeletionGate({
  children,
  onReset = resetBrowser,
}: {
  children: ReactNode
  onReset?: () => void
}) {
  const t = useT()
  const { data } = useWorkspaceDeletion()
  const sawPending = useRef(false)
  const baseline = useRef<string | undefined>(undefined)
  const didReset = useRef(false)

  // Reset once when this page sees a deletion finish: either it saw pending, or the generation moved since first ready.
  useEffect(() => {
    if (!data) return
    if (data.state === 'pending') {
      sawPending.current = true
      return
    }
    baseline.current ??= data.generation
    const finished = sawPending.current || data.generation !== baseline.current
    if (finished && !didReset.current) {
      didReset.current = true
      onReset()
    }
  }, [data, onReset])

  if (data?.state !== 'pending') {
    return children
  }
  return (
    <main className="main">
      <div className="page centered">
        <PageHead titleId="settings.pending.title" descriptionId="settings.pending.body" />
        <p className="muted small">{t('settings.pending.resume')}</p>
      </div>
    </main>
  )
}
