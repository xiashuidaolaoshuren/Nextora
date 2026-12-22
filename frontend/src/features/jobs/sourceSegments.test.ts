import { describe, expect, it } from 'vitest'
import { sourceSegments } from './sourceSegments'

describe('sourceSegments validation', () => {
  it('never highlights a span that is out of range, overlapping, or not equal to its quote', () => {
    const rawText = 'Excel and SQL'

    const outOfRange = sourceSegments(rawText, [{ id: 'a', start: 8, end: 99, quote: 'SQL' }])
    const overlapping = sourceSegments(rawText, [
      { id: 'b', start: 0, end: 5, quote: 'Excel' },
      { id: 'c', start: 3, end: 9, quote: 'el and ' },
    ])
    const mismatch = sourceSegments(rawText, [{ id: 'd', start: 0, end: 5, quote: 'excel' }])

    expect(outOfRange).toEqual([{ text: rawText, id: null }])
    expect(overlapping.some((s) => s.id === 'c')).toBe(false)
    expect(overlapping.find((s) => s.id === 'b')?.text).toBe('Excel')
    expect(mismatch).toEqual([{ text: rawText, id: null }])
  })
})

describe('sourceSegments', () => {
  it('marks only the given UTF-16 span in mixed CJK, emoji and punctuation text', () => {
    const rawText = '數據分析 📊 Analyst, 薪金: HK$24,000\n第二行'
    const start = rawText.indexOf('HK$24,000')
    const end = start + 'HK$24,000'.length

    const segments = sourceSegments(rawText, [{ id: 'salary', start, end }])

    expect(segments).toEqual([
      { text: '數據分析 📊 Analyst, 薪金: ', id: null },
      { text: 'HK$24,000', id: 'salary' },
      { text: '\n第二行', id: null },
    ])
    expect(segments.map((s) => s.text).join('')).toBe(rawText)
  })

  it('marks only the server span when the same quote appears twice', () => {
    const rawText = 'Excel and SQL. Excel again.'
    const second = rawText.lastIndexOf('Excel')

    const segments = sourceSegments(rawText, [{ id: 'r1', start: second, end: second + 5 }])

    expect(segments).toEqual([
      { text: 'Excel and SQL. ', id: null },
      { text: 'Excel', id: 'r1' },
      { text: ' again.', id: null },
    ])
  })

  it('keeps a span that crosses a CRLF line break as one marked range', () => {
    const rawText = 'Must have\r\nSQL skills'
    const start = rawText.indexOf('have')
    const end = rawText.indexOf('SQL') + 3

    const segments = sourceSegments(rawText, [{ id: 'x', start, end }])

    expect(segments).toEqual([
      { text: 'Must ', id: null },
      { text: 'have\r\nSQL', id: 'x' },
      { text: ' skills', id: null },
    ])
  })
})
