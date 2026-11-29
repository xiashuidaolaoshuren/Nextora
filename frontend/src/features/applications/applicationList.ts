import { compareDeadlines } from '../common/dates'
import type { ApplicationStatus } from './applicationVm'

export type ApplicationSort = 'deadline' | 'recent'
export type StatusFilter = 'all' | ApplicationStatus

export interface ApplicationListRow {
  title: { kind: 'untitled' } | { kind: 'text'; value: string }
  company: string | null
  status: ApplicationStatus
  deadline: string | null
  updatedAt: string
}

// Case-insensitive match on the Job title or company. Chinese text is matched as written.
export function filterApplications<T extends ApplicationListRow>(rows: T[], query: string, status: StatusFilter): T[] {
  const needle = query.trim().toLowerCase()
  return rows.filter((row) => {
    if (status !== 'all' && row.status !== status) {
      return false
    }
    if (!needle) {
      return true
    }
    const title = row.title.kind === 'text' ? row.title.value : ''
    return `${title} ${row.company ?? ''}`.toLowerCase().includes(needle)
  })
}

// Deadline: soonest first, undated last. Recent: most recently updated first.
export function sortApplications<T extends ApplicationListRow>(rows: T[], sort: ApplicationSort): T[] {
  const copy = rows.slice()
  if (sort === 'recent') {
    return copy.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
  }
  return copy.sort((a, b) => compareDeadlines(a.deadline, b.deadline))
}
