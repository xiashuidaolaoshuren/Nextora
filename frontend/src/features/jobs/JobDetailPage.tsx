import { useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { useT } from '../../i18n/useT'
import { AssessmentPanels } from '../matching/AssessmentPanels'
import { toJobDetailVm } from './jobVm'
import { FieldList } from './FieldList'
import { JobAttempts } from './JobAttempts'
import { RemoveJobDialog } from './RemoveJobDialog'
import { RequirementsEditor } from './RequirementsEditor'
import { useJob } from './useJob'

function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function JobDetailPage() {
  const t = useT()
  const navigate = useNavigate()
  const { jobId = '' } = useParams()
  const job = useJob(jobId)
  const [removing, setRemoving] = useState(false)

  if (job.isPending) {
    return (
      <div className="page">
        <p className="muted">{t('jobs.loading')}</p>
      </div>
    )
  }
  if (job.isError || !job.data) {
    return (
      <div className="page centered">
        <ErrorNotice problem={problemOf(job.error)} />
        <button type="button" className="back" onClick={() => navigate('/jobs')}>
          {t('job.back')}
        </button>
      </div>
    )
  }
  const vm = toJobDetailVm(job.data)
  const originalLines = vm.originalText === null ? null : vm.originalText.split('\n')

  return (
    <div className="page">
      <button type="button" className="back" onClick={() => navigate('/jobs')}>
        {t('job.back')}
      </button>
      <header className="job-head">
        <div className="od-fill">
          <h1 className="page-title">
            {vm.title.kind === 'untitled' ? t('jobs.untitled') : vm.title.value}
          </h1>
          {vm.company ? (
            <div className="job-meta">
              <span>{vm.company}</span>
            </div>
          ) : null}
        </div>
        <div className="page-actions">
          <button type="button" className="btn btn-danger" onClick={() => setRemoving(true)}>
            {t('job.remove.open')}
          </button>
        </div>
      </header>
      <div className="job-layout">
        <section className="card orig-pane" aria-labelledby="orig-h">
          <div className="orig-head">
            <h2 id="orig-h">{t('job.original.title')}</h2>
          </div>
          <div className="orig-text" id="orig-text">
            {originalLines === null ? (
              <p className="muted">{t('job.original.empty')}</p>
            ) : (
              originalLines.map((line, index) => <p key={index}>{line}</p>)
            )}
          </div>
          <div className="orig-foot">
            {vm.sourceUrl ? (
              <>
                <span className="od-truncate">{vm.sourceUrl}</span>
                <span>{t('job.original.sourceNote')}</span>
              </>
            ) : (
              <span>{t('job.original.noSource')}</span>
            )}
          </div>
        </section>
        <div className="job-details">
          <FieldList job={job.data} />
          <RequirementsEditor job={job.data} />
          <AssessmentPanels job={job.data} />
          <JobAttempts job={job.data} />
        </div>
      </div>
      {removing ? <RemoveJobDialog job={job.data} onClose={() => setRemoving(false)} /> : null}
    </div>
  )
}
