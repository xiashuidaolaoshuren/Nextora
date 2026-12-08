import { useMemo, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import type { ProblemBody } from '../../api/problem'
import { invalidateAssessments } from '../matching/assessmentQueries'
import { useHongKongRollover } from '../matching/useHongKongRollover'
import { EmptyState } from '../../ui/EmptyState'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { PageHead } from '../../ui/PageHead'
import { useT } from '../../i18n/useT'
import { filterJobs, sortJobs, type JobSort } from './jobList'
import { toJobRowVm } from './jobVm'
import { NewJobDialog } from './NewJobDialog'
import { DeadlineCell } from '../applications/DeadlineCell'
import { useJobs } from './useJobs'

// Advisory counts only. The server computes them; this component only displays them.
function EligibilityCounts({ counts }: { counts: { conflictCount: number; unknownCount: number } | null }) {
  const t = useT()
  if (counts === null) {
    return null
  }
  if (counts.conflictCount === 0 && counts.unknownCount === 0) {
    return <span className="muted small">{t('jobs.count.none')}</span>
  }
  return (
    <span className="counts">
      {counts.conflictCount > 0 ? (
        <span className="count-line c-conflict">{t('jobs.count.conflict', { count: counts.conflictCount })}</span>
      ) : null}
      {counts.unknownCount > 0 ? (
        <span className="count-line c-unknown">{t('jobs.count.unknown', { count: counts.unknownCount })}</span>
      ) : null}
    </span>
  )
}

// The client throws the parsed Problem body; anything else (for example a network failure) has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function JobsPage() {
  const t = useT()
  const navigate = useNavigate()
  const jobs = useJobs()
  const [query, setQuery] = useState('')
  const [sort, setSort] = useState<JobSort>('deadline')
  const [creating, setCreating] = useState(false)
  const queryClient = useQueryClient()
  // Every row is assessed on the same Hong Kong day, so the first summary's date stands for the list.
  const assessmentDate = (jobs.data ?? []).map(toJobRowVm).find((row) => row.eligibility)?.eligibility?.assessmentDate
  useHongKongRollover(assessmentDate, () => {
    void invalidateAssessments(queryClient)
  })

  const visible = useMemo(
    () => sortJobs(filterJobs(jobs.data ?? [], query), sort),
    [jobs.data, query, sort],
  )

  let body
  if (jobs.isPending) {
    body = (
      <section className="card" aria-busy="true" aria-label={t('jobs.loading')}>
        <p className="muted">{t('jobs.loading')}</p>
      </section>
    )
  } else if (jobs.isError) {
    body = (
      <section className="card">
        <ErrorNotice problem={problemOf(jobs.error)} />
        <button type="button" className="btn" onClick={() => jobs.refetch()}>
          {t('jobs.error.retry')}
        </button>
      </section>
    )
  } else if (!jobs.data || jobs.data.length === 0) {
    body = (
      <section className="card">
        <EmptyState titleId="jobs.empty.title" descriptionId="jobs.empty.description">
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            {t('jobs.newJob')}
          </button>
        </EmptyState>
      </section>
    )
  } else {
    const rows = visible.map(toJobRowVm)
    body = (
      <section className="card" aria-label={t('jobs.table.label')}>
        <div className="toolbar">
          <div className="search">
            <input
              className="input"
              type="search"
              aria-label={t('jobs.search.label')}
              placeholder={t('jobs.search.placeholder')}
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
          </div>
          <label className="inline">
            {t('jobs.sort.label')}
            <select
              className="select"
              aria-label={t('jobs.sort.label')}
              value={sort}
              onChange={(event) => setSort(event.target.value as JobSort)}
            >
              <option value="deadline">{t('jobs.sort.deadline')}</option>
              <option value="recent">{t('jobs.sort.recent')}</option>
              <option value="title">{t('jobs.sort.title')}</option>
            </select>
          </label>
        </div>
        {rows.length === 0 ? (
          <EmptyState titleId="jobs.noMatch.title" descriptionId="jobs.noMatch.description">
            <button type="button" className="btn" onClick={() => setQuery('')}>
              {t('jobs.noMatch.clear')}
            </button>
          </EmptyState>
        ) : (
          <div className="table-wrap">
            <table className="table" aria-label={t('jobs.table.label')}>
              <thead>
                <tr>
                  <th scope="col">{t('jobs.column.job')}</th>
                  <th scope="col">{t('jobs.column.eligibility')}</th>
                  <th scope="col">{t('jobs.column.deadline')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>
                      <button
                        type="button"
                        className="cell-title"
                        onClick={() => navigate(`/jobs/${row.id}`)}
                      >
                        {row.title.kind === 'untitled' ? t('jobs.untitled') : row.title.value}
                      </button>
                      {row.company ? <span className="cell-sub">{row.company}</span> : null}
                    </td>
                    <td>
                      <EligibilityCounts counts={row.eligibility} />
                    </td>
                    <td>
                      <DeadlineCell deadline={row.deadline} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    )
  }

  return (
    <div className="page">
      <PageHead
        titleId="jobs.title"
        descriptionId="jobs.description"
        actions={
          <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
            {t('jobs.newJob')}
          </button>
        }
      />
      {body}
      <NewJobDialog open={creating} onClose={() => setCreating(false)} />
    </div>
  )
}
