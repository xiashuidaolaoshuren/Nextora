import { describe, expect, it } from 'vitest'
import { deadlineHint, formatDate, formatPartialDate, formatTimestamp, todayInHongKong } from './dates'

describe('deadlineHint', () => {
  const today = '2026-11-20'

  it('reports overdue, today, tomorrow and up to seven days as soon, and later beyond that', () => {
    expect(deadlineHint('2026-11-19', today)).toEqual({ kind: 'overdue', days: 1 })
    expect(deadlineHint('2026-11-20', today)).toEqual({ kind: 'soon', days: 0 })
    expect(deadlineHint('2026-11-21', today)).toEqual({ kind: 'soon', days: 1 })
    expect(deadlineHint('2026-11-27', today)).toEqual({ kind: 'soon', days: 7 })
    expect(deadlineHint('2026-11-28', today)).toEqual({ kind: 'later', days: 8 })
  })

  it('reports no deadline when the date is missing', () => {
    expect(deadlineHint(null, today)).toEqual({ kind: 'none' })
  })
})

describe('todayInHongKong', () => {
  it('uses the Hong Kong calendar day, so the day rolls at Hong Kong midnight rather than UTC', () => {
    expect(todayInHongKong(new Date('2026-11-20T15:59:00Z'))).toBe('2026-11-20')
    expect(todayInHongKong(new Date('2026-11-20T16:00:00Z'))).toBe('2026-11-21')
  })
})

describe('date formatting', () => {
  it('formats a calendar date without shifting it by a time zone', () => {
    expect(formatDate('2026-11-20', 'en-HK')).toBe('20 Nov 2026')
  })

  it('formats a timestamp in Hong Kong time', () => {
    expect(formatTimestamp('2026-11-20T15:59:00Z', 'en-HK')).toContain('23:59')
  })

  it('formats a date in the active locale rather than always in English', () => {
    expect(formatDate('2026-11-20', 'zh-HK')).toContain('11月')
    expect(formatTimestamp('2026-11-20T15:59:00Z', 'zh-HK')).toContain('11月')
  })

  it('formats a partial evidence date at the precision it was given', () => {
    expect(formatPartialDate('2025-06-30', 'en-HK')).toBe('30 Jun 2025')
    expect(formatPartialDate('2025-06', 'en-HK')).toBe('Jun 2025')
    expect(formatPartialDate('2025', 'en-HK')).toBe('2025')
  })

  it('leaves an unrecognised evidence date unchanged without throwing', () => {
    expect(formatPartialDate('', 'en-HK')).toBe('')
    expect(formatPartialDate('not-a-date', 'en-HK')).toBe('not-a-date')
    expect(formatPartialDate('2025-13', 'en-HK')).toBe('2025-13')
  })
})
