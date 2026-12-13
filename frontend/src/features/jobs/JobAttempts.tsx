import { useMemo } from 'react'
import { useNavigate } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useIntl } from 'react-intl'
import { formatTimestamp } from '../common/dates'
import { toApplicationRowVm } from '../applications/applicationVm'
import { DeadlineCell } from '../applications/DeadlineCell'
import { useApplications } from '../applications/useApplications'
import { useCreateApplication } from '../applications/useCreateApplication'
import { SubmittedCvName } from '../cvs/SubmittedCvName'
import type { Job } from './jobVm'

// Attempts for this Job only. Each keeps its own status and history; starting one needs no model action.
export function JobAttempts({ job }: { job: Job }) {
  const t = useT()
  const { locale } = useIntl()
  const navigate = useNavigate()
  const applications = useApplications()
  const create = useCreateApplication()

  const attempts = useMemo(
    () => (applications.data ?? []).filter((app) => app.jobId === job.id).map(toApplicationRowVm),
    [applications.data, job.id],
  )

  let body
  if (applications.isError) {
    body = <ErrorNotice problem={applications.error as ProblemBody} />
  } else if (attempts.length === 0) {
    body = <p className="muted">{t('job.attempts.empty')}</p>
  } else {
    body = (
      <div className="attempts">
        {attempts.map((row) => (
          <button
            key={row.id}
            type="button"
            className="card attempt"
            onClick={() => navigate(`/applications/${row.id}`)}
          >
            <div>
              <div className="od-cluster">{t(row.statusLabelId)}</div>
              <div className="attempt-meta">
                <span>
                  {row.cv.kind === 'pinned' ? <SubmittedCvName cvVersionId={row.cv.id} /> : t('applications.cv.unknown')}
                </span>
                <span>
                  <DeadlineCell deadline={row.deadline} />
                </span>
                <span>{formatTimestamp(row.updatedAt, locale)}</span>
              </div>
            </div>
          </button>
        ))}
      </div>
    )
  }

  return (
    <section className="card" aria-labelledby="job-attempts-title">
      <div className="card-head">
        <h2 id="job-attempts-title" className="od-fill">
          {t('job.attempts.title')}
        </h2>
        <button
          type="button"
          className="btn"
          disabled={create.isPending}
          onClick={() => create.mutate({ jobId: job.id, ...(job.deadline ? { deadline: job.deadline } : {}) }, {
            onSuccess: (application) => navigate(`/applications/${application?.id ?? ''}`),
          })}
        >
          {t('job.attempts.start')}
        </button>
      </div>
      <div className="card-body job-attempts-body">
        <p className="muted">{t('job.attempts.intro')}</p>
        {create.isError ? <ErrorNotice problem={create.error as ProblemBody} /> : null}
        {body}
      </div>
    </section>
  )
}
