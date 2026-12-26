import { useEffect, useRef } from 'react'
import { sourceSegments, type SourceSegment } from './sourceSegments'
import type { JobReviewVm } from './jobVm'
import { useT } from '../../i18n/useT'

export interface SanitizationMark {
  start: number
  end: number
  reason: string
}

// The original text with each server-verified span marked. Text is shown exactly as stored: nothing is trimmed or converted.
export function OriginalText({
  rawText,
  reviews,
  highlight,
  sanitizations,
}: {
  rawText: string
  reviews: JobReviewVm[]
  highlight: string | null
  sanitizations: SanitizationMark[]
}) {
  const t = useT()
  const markRef = useRef<HTMLElement | null>(null)
  // Text withheld from the model is marked first; a quote that overlaps it is not marked, so the excluded mark stays whole.
  const excluded = sanitizations
    .filter((s) => s.reason === 'apparent_model_instruction')
    .map((s, index) => ({ id: `excluded-${index}`, start: s.start, end: s.end, quote: null }))
  const grouped = new Map<string, { ids: string[]; start: number; end: number; quote: string | null }>()
  for (const review of reviews) {
    if (review.quoteStatus !== 'verified' || review.span == null) continue
    const start = review.span.start
    const end = review.span.end
    const quote = review.quote ?? null
    if (excluded.some((e) => start < e.end && e.start < end)) continue
    const key = `${start}:${end}:${quote ?? ''}`
    const existing = grouped.get(key)
    if (existing) existing.ids.push(review.field)
    else grouped.set(key, { ids: [review.field], start, end, quote })
  }
  const quotes = Array.from(grouped.values()).map((g) => ({
    id: g.ids.join('|'),
    start: g.start,
    end: g.end,
    quote: g.quote,
  }))
  const segments = sourceSegments(rawText, [...excluded, ...quotes])

  useEffect(() => {
    const mark = markRef.current
    if (highlight && mark) {
      mark.focus()
      if (typeof mark.scrollIntoView === 'function') {
        const reduced = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches
        mark.scrollIntoView({ block: 'center', behavior: reduced ? 'auto' : 'smooth' })
      }
    }
  }, [highlight])

  return (
    <>
      {splitLines(segments).map((line, index) => (
        <p key={index}>
          {line.map((piece, pieceIndex) =>
            piece.id === null ? (
              <span key={pieceIndex}>{piece.text}</span>
            ) : piece.id.startsWith('excluded-') ? (
              <mark key={pieceIndex} className="excluded" aria-describedby="excluded-note">
                {piece.text}
              </mark>
            ) : (
              <mark
                key={pieceIndex}
                className={`quote${piece.id.split('|').includes(highlight ?? '') ? ' is-hl' : ''}`}
                id={`qt-${piece.id}`}
                tabIndex={-1}
                ref={piece.id.split('|').includes(highlight ?? '') ? (node) => { markRef.current = node } : undefined}
              >
                {piece.text}
              </mark>
            ),
          )}
        </p>
      ))}
      {excluded.length > 0 ? (
        <p id="excluded-note" className="excluded-note">
          {t('job.original.excluded')}
        </p>
      ) : null}
    </>
  )
}

// A marked span may cross a line break; split each segment at line breaks so each line is one paragraph.
function splitLines(segments: SourceSegment[]): SourceSegment[][] {
  const lines: SourceSegment[][] = [[]]
  for (const segment of segments) {
    const parts = segment.text.split('\n')
    parts.forEach((part, index) => {
      if (index > 0) {
        lines.push([])
      }
      if (part !== '') {
        lines[lines.length - 1].push({ text: part, id: segment.id })
      }
    })
  }
  return lines
}
