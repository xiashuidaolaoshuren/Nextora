import type { JobSummary } from './jobVm'

export type JobSort = 'deadline' | 'recent' | 'title'

// Matches the title, company, poster and district. Case-insensitive; Chinese text is compared as given.
export function filterJobs(jobs: JobSummary[], query: string): JobSummary[] {
  const needle = query.trim().toLowerCase()
  if (needle === '') {
    return jobs
  }
  return jobs.filter((job) =>
    [job.title, job.hiringCompany, job.posterName, job.district]
      .filter((value): value is string => typeof value === 'string')
      .some((value) => value.toLowerCase().includes(needle)),
  )
}

// Deadlines soonest first with undated Jobs last; recently added newest first; titles A to Z with untitled last.
export function sortJobs(jobs: JobSummary[], sort: JobSort): JobSummary[] {
  const copy = jobs.slice()
  if (sort === 'recent') {
    return copy.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
  }
  if (sort === 'title') {
    return copy.sort((a, b) => {
      const ta = a.title?.trim() ?? ''
      const tb = b.title?.trim() ?? ''
      if (ta === '' || tb === '') {
        return ta === tb ? 0 : ta === '' ? 1 : -1
      }
      return ta.localeCompare(tb)
    })
  }
  return copy.sort((a, b) => {
    const da = a.deadline ?? null
    const db = b.deadline ?? null
    if (da === null || db === null) {
      return da === db ? 0 : da === null ? 1 : -1
    }
    return da.localeCompare(db)
  })
}
