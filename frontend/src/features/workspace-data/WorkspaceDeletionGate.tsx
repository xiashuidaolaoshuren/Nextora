import { useEffect, useRef, type ReactNode } from 'react'
import { useT } from '../../i18n/useT'
import { PageHead } from '../../ui/PageHead'
import { useWorkspaceDeletion } from './useWorkspaceDeletion'

// A full reload drops every cached query, the Job draft and all component state.
export function resetBrowser() {
  window.location.replace('/')
}

// The initial status is established before the workspace mounts, so a missed deletion cannot leave stale content.
// While a deletion is pending or resetting, the whole workspace is replaced by a status screen, so no page can read or write it.
export function WorkspaceDeletionGate({
  children,
  onReset = resetBrowser,
}: {
  children: ReactNode
  onReset?: () => void
}) {
  const t = useT()
  const deletionStatus = useWorkspaceDeletion()
  const { data } = deletionStatus
  const sawPending = useRef(false)
  const baseline = useRef<string | undefined>(undefined)
  const didReset = useRef(false)
  let resetting = false
  if (data) {
    if (data.state === 'pending') {
      sawPending.current = true
    } else {
      if (baseline.current === undefined) baseline.current = data.generation
      resetting = sawPending.current || data.generation !== baseline.current
    }
  }

  // Reset once when this page sees a deletion finish: either it saw pending, or the generation moved since first ready.
  useEffect(() => {
    if (!resetting || didReset.current) return
    didReset.current = true
    onReset()
  }, [resetting, onReset])

  if (!data) {
    if (deletionStatus.isError && !deletionStatus.isFetching) {
      return (
        <main className="main">
          <div className="page centered">
            <p role="alert">{t('shell.status.unreachable')}</p>
            <button type="button" className="btn" onClick={() => void deletionStatus.refetch()}>
              {t('shell.status.retry')}
            </button>
          </div>
        </main>
      )
    }
    return (
      <main className="main">
        <div className="page centered">
          <p role="status">{t('shell.status.loading')}</p>
        </div>
      </main>
    )
  }
  if (data.state !== 'pending' && !resetting) {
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
