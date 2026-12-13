import { useMemo, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { useJobs } from '../jobs/useJobs'
import { ApplicationSheet } from './ApplicationSheet'
import { NewApplicationDialog } from './NewApplicationDialog'
import { applicationStatuses, statusMessageId } from './applicationVm'
import { filterApplications, sortApplications, type ApplicationSort, type StatusFilter } from './applicationList'
import { useT } from '../../i18n/useT'
import { EmptyState } from '../../ui/EmptyState'
import { PageHead } from '../../ui/PageHead'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { ProblemBody } from '../../api/problem'
import { useIntl } from 'react-intl'
import { formatTimestamp } from '../common/dates'
import { DeadlineCell } from './DeadlineCell'
import { toApplicationRowVm } from './applicationVm'
import { useApplications } from './useApplications'
import { SubmittedCvName } from '../cvs/SubmittedCvName'

// The client throws the parsed Problem body; anything else (for example a network failure) has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function ApplicationsPage() {
  const t = useT()
  const { locale } = useIntl()
  const navigate = useNavigate()
  const { applicationId } = useParams()
  const applications = useApplications()
  const jobs = useJobs()
  const [creating, setCreating] = useState(false)
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState<StatusFilter>('all')
  const [sort, setSort] = useState<ApplicationSort>('deadline')

  const all = useMemo(() => (applications.data ?? []).map(toApplicationRowVm), [applications.data])
  const rows = useMemo(
    () => sortApplications(filterApplications(all, query, status), sort),
    [all, query, status, sort],
  )
  const toolbar = (
    <div className="toolbar">
      <div className="search">
        <input
          className="input"
          type="search"
          aria-label={t('applications.search.label')}
          placeholder={t('applications.search.placeholder')}
          value={query}
          onChange={(event) => setQuery(event.target.value)}
        />
      </div>
      <label className="inline">
        {t('applications.status.filter')}
        <select
          className="select"
          aria-label={t('applications.status.filter')}
          value={status}
          onChange={(event) => setStatus(event.target.value as StatusFilter)}
        >
          <option value="all">{t('applications.status.all')}</option>
          {applicationStatuses.map((code) => (
            <option key={code} value={code}>
              {t(statusMessageId(code))}
            </option>
          ))}
        </select>
      </label>
      <label className="inline">
        {t('applications.sort.label')}
        <select
          className="select"
          aria-label={t('applications.sort.label')}
          value={sort}
          onChange={(event) => setSort(event.target.value as ApplicationSort)}
        >
          <option value="deadline">{t('applications.sort.deadline')}</option>
          <option value="recent">{t('applications.sort.recent')}</option>
        </select>
      </label>
    </div>
  )

  let body
  if (applications.isPending) {
    body = (
      <section className="card" aria-busy="true" aria-label={t('applications.loading')}>
        <p className="muted">{t('applications.loading')}</p>
      </section>
    )
  } else if (applications.isError) {
    body = (
      <section className="card">
        <ErrorNotice problem={problemOf(applications.error)} />
        <button type="button" className="btn" onClick={() => applications.refetch()}>
          {t('applications.error.retry')}
        </button>
      </section>
    )
  } else if (all.length === 0) {
    body = (
      <section className="card">
        <EmptyState titleId="applications.empty.title" descriptionId="applications.empty.description">
          <button type="button" className="btn btn-primary" onClick={() => navigate('/jobs')}>
            {t('applications.empty.goToJobs')}
          </button>
        </EmptyState>
      </section>
    )
  } else if (rows.length === 0) {
    body = (
      <section className="card">
        {toolbar}
        <EmptyState titleId="applications.noMatch.title" descriptionId="applications.noMatch.description">
          <button
            type="button"
            className="btn"
            onClick={() => {
              setQuery('')
              setStatus('all')
            }}
          >
            {t('applications.noMatch.clear')}
          </button>
        </EmptyState>
      </section>
    )
  } else {
    body = (
      <section className="card">
        {toolbar}
        <div className="table-wrap">
          <table className="table table-apps" aria-label={t('applications.table.label')}>
            <thead>
              <tr>
                <th scope="col">{t('applications.column.job')}</th>
                <th scope="col">{t('applications.column.status')}</th>
                <th scope="col">{t('applications.column.cv')}</th>
                <th scope="col">{t('applications.column.deadline')}</th>
                <th scope="col">{t('applications.column.updated')}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.id}>
                  <td>
                    <button
                      type="button"
                      className="cell-title"
                      data-application-id={row.id}
                      onClick={() => navigate(`/applications/${row.id}`)}
                    >
                      {row.title.kind === 'untitled' ? t('jobs.untitled') : row.title.value}
                    </button>
                    {row.company ? <span className="cell-sub">{row.company}</span> : null}
                  </td>
                  <td>{t(row.statusLabelId)}</td>
                  <td>
                    {row.cv.kind === 'pinned' ? (
                      <SubmittedCvName cvVersionId={row.cv.id} />
                    ) : (
                      <>
                        {t('applications.cv.unknown')}
                        <span className="cell-sub">{t('applications.cv.notRecorded')}</span>
                      </>
                    )}
                  </td>
                  <td>
                    <DeadlineCell deadline={row.deadline} />
                  </td>
                  <td>{formatTimestamp(row.updatedAt, locale)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    )
  }

  const hasJobs = (jobs.data?.length ?? 0) > 0

  return (
    <div className="page">
      <PageHead
        titleId="applications.title"
        descriptionId="applications.description"
        actions={
          hasJobs ? (
            <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
              {t('applications.new.open')}
            </button>
          ) : undefined
        }
      />
      {body}
      {applicationId ? (
        <ApplicationSheet applicationId={applicationId} onClose={() => navigate('/applications')} />
      ) : null}
      <NewApplicationDialog open={creating} onClose={() => setCreating(false)} />
    </div>
  )
}
