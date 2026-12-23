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
  const quotes = reviews
    .filter((r) => r.quoteStatus === 'verified' && r.span != null)
    .map((r) => ({ id: r.field, start: r.span!.start, end: r.span!.end, quote: r.quote ?? null }))
    .filter((q) => !excluded.some((e) => q.start < e.end && e.start < q.end))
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
                className={`quote${highlight === piece.id ? ' is-hl' : ''}`}
                id={`qt-${piece.id}`}
                tabIndex={-1}
                ref={highlight === piece.id ? (node) => { markRef.current = node } : undefined}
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
