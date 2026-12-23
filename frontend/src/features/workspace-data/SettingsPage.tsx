import type { ProblemBody } from '../../api/problem'
import { useEffect, useRef, useState } from 'react'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { PageHead } from '../../ui/PageHead'
import { useExportWorkspace } from './useExportWorkspace'
import { useWorkspaceDeletion } from './useWorkspaceDeletion'
import { WorkspaceDeleteDialog } from './WorkspaceDeleteDialog'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function SettingsPage() {
  const t = useT()
  const exportWorkspace = useExportWorkspace()
  const [deleteOpen, setDeleteOpen] = useState(false)
  const [deleteGeneration, setDeleteGeneration] = useState<string | null>(null)
  const deletionStatus = useWorkspaceDeletion()
  const canOpenDelete = deletionStatus.data?.state === 'ready' && !deletionStatus.isFetching
  const deleteTrigger = useRef<HTMLButtonElement>(null)
  const wasOpen = useRef(false)

  // Focus goes back only after the modal has left the page: everything outside an open modal is inert.
  useEffect(() => {
    if (wasOpen.current && !deleteOpen) deleteTrigger.current?.focus()
    wasOpen.current = deleteOpen
  }, [deleteOpen])

  return (
    <div className="page centered">
      <PageHead titleId="settings.title" descriptionId="settings.description" />
      <div className="settings-stack">
        <section className="card card-pad settings-card" aria-labelledby="settings-export-title">
          <h2 id="settings-export-title" className="card-title">
            {t('settings.export.title')}
          </h2>
          <p>{t('settings.export.body')}</p>
          <p className="muted small">{t('settings.export.notRestore')}</p>
          {exportWorkspace.isError ? <ErrorNotice problem={problemOf(exportWorkspace.error)} /> : null}
          <button
            type="button"
            className="btn"
            aria-disabled={exportWorkspace.isPending || undefined}
            onClick={() => {
              // aria-disabled, not disabled: a disabled button would drop keyboard focus.
              if (!exportWorkspace.isPending) exportWorkspace.mutate()
            }}
          >
            {t('settings.export.button')}
          </button>
        </section>
        <section className="card card-pad settings-card" aria-labelledby="settings-delete-title">
          <h2 id="settings-delete-title" className="card-title">
            {t('settings.deleteAll.sectionTitle')}
          </h2>
          <p>{t('settings.deleteAll.sectionBody')}</p>
          <button
            ref={deleteTrigger}
            type="button"
            className="btn btn-danger"
            aria-disabled={!canOpenDelete || undefined}
            onClick={() => {
              if (!canOpenDelete || !deletionStatus.data) return
              setDeleteGeneration(deletionStatus.data.generation)
              setDeleteOpen(true)
            }}
          >
            {t('settings.deleteAll.open')}
          </button>
        </section>
      </div>
      {deleteOpen && deleteGeneration !== null ? (
        <WorkspaceDeleteDialog generation={deleteGeneration} onClose={() => setDeleteOpen(false)} />
      ) : null}
    </div>
  )
}
