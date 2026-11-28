// Deadlines are calendar dates (YYYY-MM-DD) and are compared as days in Hong Kong, the Candidate's region.

export type DeadlineHint =
  | { kind: 'none' }
  | { kind: 'overdue'; days: number }
  | { kind: 'soon'; days: number }
  | { kind: 'later'; days: number }

const SOON_WINDOW_DAYS = 7
const DAY_MS = 86_400_000

// Whole calendar days from `from` to `to`, both YYYY-MM-DD, using UTC midnight so time zones cannot shift a day.
function dayDifference(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY_MS)
}

// `today` is injected so tests and the page use the same calendar day.
export function deadlineHint(deadline: string | null, today: string): DeadlineHint {
  if (!deadline) {
    return { kind: 'none' }
  }
  const days = dayDifference(today, deadline)
  if (days < 0) {
    return { kind: 'overdue', days: -days }
  }
  if (days <= SOON_WINDOW_DAYS) {
    return { kind: 'soon', days }
  }
  return { kind: 'later', days }
}

// The calendar day in Hong Kong for an instant, as YYYY-MM-DD.
export function todayInHongKong(now: Date): string {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Hong_Kong',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(now)
  const value = (type: string) => parts.find((part) => part.type === type)?.value ?? ''
  return `${value('year')}-${value('month')}-${value('day')}`
}

// A calendar date, shown without any time-zone shift.
export function formatDate(isoDate: string): string {
  return new Intl.DateTimeFormat('en-HK', {
    timeZone: 'UTC',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  }).format(new Date(`${isoDate}T00:00:00Z`))
}

// An instant, shown in Hong Kong time.
export function formatTimestamp(isoInstant: string): string {
  return new Intl.DateTimeFormat('en-HK', {
    timeZone: 'Asia/Hong_Kong',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(isoInstant))
}
