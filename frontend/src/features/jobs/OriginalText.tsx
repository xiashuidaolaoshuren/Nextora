import { useEffect, useRef } from 'react'
import { sourceSegments, type SourceSegment } from './sourceSegments'
import type { JobReviewVm } from './jobVm'

// The original text with each server-verified span marked. Text is shown exactly as stored: nothing is trimmed or converted.
export function OriginalText({
  rawText,
  reviews,
  highlight,
}: {
  rawText: string
  reviews: JobReviewVm[]
  highlight: string | null
}) {
  const markRef = useRef<HTMLElement | null>(null)
  const spans = reviews
    .filter((r) => r.quoteStatus === 'verified' && r.span != null)
    .map((r) => ({ id: r.field, start: r.span!.start, end: r.span!.end, quote: r.quote ?? null }))
  const segments = sourceSegments(rawText, spans)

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
