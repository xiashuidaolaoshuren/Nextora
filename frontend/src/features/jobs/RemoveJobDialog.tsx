import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { useNavigate } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import type { Job } from './jobVm'
import { JOBS_QUERY_KEY } from './useJobs'
import { useRemoveJob } from './useRemoveJob'

// Mounted only while open. Cancel and Escape close it and send nothing; Confirm runs the approval and delete.
export function RemoveJobDialog({ job, onClose }: { job: Job; onClose: () => void }) {
  const t = useT()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const ref = useRef<HTMLDialogElement>(null)
  const remove = useRemoveJob(job.id)

  // The dialog is unmounted rather than closed, so the browser does not restore focus by itself.
  // The opener is read at first render, before the modal makes the page behind it inert.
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

  function confirm() {
    remove.mutate(undefined, {
      onSuccess: () => onClose(),
      onError: (error) => {
        // Already gone: nothing to keep, so leave the page as a removed Job would be.
        if ((error as ProblemBody | undefined)?.code === 'NOT_FOUND') {
          void queryClient.invalidateQueries({ queryKey: JOBS_QUERY_KEY })
          onClose()
          navigate('/jobs')
        }
      },
    })
  }

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby="remove-job-title"
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id="remove-job-title">{t('job.remove.title')}</h2>
          <p>{t('job.remove.consequence')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('job.remove.close')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      {remove.isError && (remove.error as ProblemBody | undefined)?.code !== 'NOT_FOUND' ? (
        <div className="dlg-body">
          <ErrorNotice problem={remove.error as ProblemBody} />
        </div>
      ) : null}
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('job.remove.cancel')}
        </button>
        <button type="button" className="btn btn-danger-solid" disabled={remove.isPending} onClick={confirm}>
          {t('job.remove.confirm')}
        </button>
      </div>
    </dialog>
  )
}
