import { useState, type KeyboardEvent } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { AssessmentPanels } from '../matching/AssessmentPanels'
import { toJobDetailVm } from './jobVm'
import { ExtractJobPanel } from './ExtractJobPanel'
import { FieldList, LABEL_IDS } from './FieldList'
import { OriginalText } from './OriginalText'
import { JobAttempts } from './JobAttempts'
import { RemoveJobDialog } from './RemoveJobDialog'
import { RequirementsEditor } from './RequirementsEditor'
import { SuggestionProvider } from './SuggestionProvider'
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
  // The field whose verified quote is shown in the original text, if any.
  const [highlight, setHighlight] = useState<string | null>(null)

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
  // The translated name of a field, used in the status line and the Back control.
  const fieldLabel = (key: string) => {
    if (key === 'salaryMinHkdMonthly' || key === 'salaryMaxHkdMonthly') {
      return t('job.field.salary')
    }
    const id = (LABEL_IDS as Record<string, MessageId | undefined>)[key]
    return id ? t(id) : key
  }
  const focusSource = (field: string) => {
    const rowKey = field === 'salaryMinHkdMonthly' || field === 'salaryMaxHkdMonthly' ? 'salary' : field
    document
      .querySelector<HTMLElement>(`#field-${rowKey} .quote-btn[data-source-field="${field}"]`)
      ?.focus()
  }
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
        <section
          className="card orig-pane"
          aria-labelledby="orig-h"
          onKeyDown={(event: KeyboardEvent) => {
            if (event.key === 'Escape' && highlight !== null) {
              const field = highlight
              setHighlight(null)
              // The highlight is cleared, and focus returns to the quote control that showed it.
              focusSource(field)
            }
          }}
        >
          <div className="orig-head">
            <h2 id="orig-h">{t('job.original.title')}</h2>
          </div>
          <div className="orig-text" id="orig-text">
            {originalLines === null || job.data.rawText == null ? (
              <p className="muted">{t('job.original.empty')}</p>
            ) : (
              <OriginalText
                rawText={job.data.rawText}
                reviews={job.data.reviews ?? []}
                highlight={highlight}
                sanitizations={job.data.sanitizations ?? []}
              />
            )}
          </div>
          <p className="sr-only" role="status">
            {highlight !== null ? t('job.review.showing', { field: fieldLabel(highlight) }) : ''}
          </p>
          <div className="orig-foot">
            {vm.sourceUrl ? (
              <>
                <span className="od-truncate">{vm.sourceUrl}</span>
                <span>{t('job.original.sourceNote')}</span>
              </>
            ) : (
              <span>{t('job.original.noSource')}</span>
            )}
            {highlight !== null ? (
              <button
                type="button"
                className="link"
                onClick={() => {
                  const field = highlight
                  setHighlight(null)
                  focusSource(field)
                }}
              >
                {t('job.review.back', { field: fieldLabel(highlight) })}
              </button>
            ) : null}
          </div>
        </section>
        <div className="job-details">
          <ExtractJobPanel jobId={job.data.id} />
          <FieldList job={job.data} onShowSource={(field) => setHighlight(field)} />
          <SuggestionProvider key={job.data.id}>
            <RequirementsEditor job={job.data} />
            <AssessmentPanels job={job.data} />
          </SuggestionProvider>
          <JobAttempts job={job.data} />
        </div>
      </div>
      {removing ? <RemoveJobDialog job={job.data} onClose={() => setRemoving(false)} /> : null}
    </div>
  )
}
