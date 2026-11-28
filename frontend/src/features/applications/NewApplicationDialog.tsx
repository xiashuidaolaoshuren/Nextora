import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import { useJobs } from '../jobs/useJobs'
import { useCreateApplication, type CreateApplicationBody } from './useCreateApplication'

// Creates an attempt for a Job. The deadline starts as the Job's deadline and can be changed or cleared.
export function NewApplicationDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const t = useT()
  const navigate = useNavigate()
  const ref = useRef<HTMLDialogElement>(null)
  const jobs = useJobs()
  const create = useCreateApplication()
  const [jobId, setJobId] = useState<string | null>(null)
  // null means "follow the Job's deadline"; a string is what the Candidate typed or chose.
  const [deadline, setDeadline] = useState<string | null>(null)
  const [notes, setNotes] = useState('')

  useEffect(() => {
    const dialog = ref.current
    if (!dialog) {
      return
    }
    if (open && !dialog.open) {
      dialog.showModal()
    } else if (!open && dialog.open) {
      dialog.close()
    }
  }, [open])

  const jobList = jobs.data ?? []
  const selectedId = jobId ?? jobList[0]?.id ?? ''
  const selectedJob = jobList.find((job) => job.id === selectedId)
  const shownDeadline = deadline ?? selectedJob?.deadline ?? ''

  function submit() {
    const body: CreateApplicationBody = { jobId: selectedId }
    if (shownDeadline) {
      body.deadline = shownDeadline
    }
    if (notes.trim()) {
      body.notes = notes.trim()
    }
    create.mutate(body, {
      onSuccess: (application) => {
        ref.current?.close()
        onClose()
        navigate(`/applications/${application?.id ?? ''}`)
      },
    })
  }

  return (
    <dialog
      ref={ref}
      className="dlg"
      aria-labelledby="new-application-title"
      onCancel={(event) => {
        event.preventDefault()
        onClose()
      }}
    >
      <div className="dlg-head">
        <div className="od-fill">
          <h2 id="new-application-title">{t('applications.new.title')}</h2>
          <p>{t('applications.new.description')}</p>
        </div>
        <button type="button" className="icon-btn" aria-label={t('applications.new.close')} onClick={onClose}>
          <CloseIcon />
        </button>
      </div>
      <div className="dlg-body">
        <div className="field">
          <label htmlFor="na-job">{t('applications.new.job')}</label>
          <select
            id="na-job"
            className="select"
            aria-label={t('applications.new.job')}
            value={selectedId}
            onChange={(event) => {
              setJobId(event.target.value)
              setDeadline(null)
            }}
          >
            {jobList.map((job) => (
              <option key={job.id} value={job.id}>
                {t('applications.new.jobOption', {
                  title: job.title ? job.title : t('jobs.untitled'),
                  company: job.hiringCompany ?? '',
                  hasCompany: job.hiringCompany ? 'yes' : 'no',
                })}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor="na-deadline">{t('applications.new.deadline')}</label>
          <input
            id="na-deadline"
            className="input"
            type="date"
            value={shownDeadline}
            onChange={(event) => setDeadline(event.target.value)}
          />
        </div>
        <div className="field">
          <label htmlFor="na-notes">{t('applications.new.notes')}</label>
          <textarea
            id="na-notes"
            className="textarea"
            value={notes}
            onChange={(event) => setNotes(event.target.value)}
          />
        </div>
        {create.isError ? <ErrorNotice problem={create.error as ProblemBody} /> : null}
      </div>
      <div className="dlg-foot">
        <button type="button" className="btn" onClick={onClose}>
          {t('applications.new.cancel')}
        </button>
        <button type="button" className="btn btn-primary" disabled={!selectedId || create.isPending} onClick={submit}>
          {t('applications.new.create')}
        </button>
      </div>
    </dialog>
  )
}
