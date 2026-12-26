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

// A calendar date in the active locale, shown without any time-zone shift.
export function formatDate(isoDate: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, {
    timeZone: 'UTC',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  }).format(new Date(`${isoDate}T00:00:00Z`))
}

// Evidence dates may be a year, a year and month, or a full date. Unknown shapes are shown unchanged.
export function formatPartialDate(value: string, locale: string): string {
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const parsed = new Date(`${value}T00:00:00Z`)
    if (!Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value) {
      return formatDate(value, locale)
    }
    return value
  }
  if (/^\d{4}-\d{2}$/.test(value)) {
    const month = Number(value.slice(5))
    if (month < 1 || month > 12) {
      return value
    }
    return new Intl.DateTimeFormat(locale, { timeZone: 'UTC', month: 'short', year: 'numeric' }).format(
      new Date(`${value}-01T00:00:00Z`),
    )
  }
  return value
}

// An instant in the active locale, shown in Hong Kong time.
export function formatTimestamp(isoInstant: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, {
    timeZone: 'Asia/Hong_Kong',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(isoInstant))
}

// Soonest deadline first, with undated items last. Shared by every list that sorts by deadline.
export function compareDeadlines(a: string | null, b: string | null): number {
  if (a === b) {
    return 0
  }
  if (a === null) {
    return 1
  }
  if (b === null) {
    return -1
  }
  return a.localeCompare(b)
}
