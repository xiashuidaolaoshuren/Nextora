// Splits the immutable original text into plain and marked runs. Offsets are the server's zero-based
// UTF-16 code-unit spans, so String.slice matches them directly. The text is never trimmed or normalized.
export interface SourceSpanRange {
  id: string
  start: number
  end: number
  // When present, the span is marked only if the original text at it equals this quote exactly.
  quote?: string | null
}

export interface SourceSegment {
  text: string
  id: string | null
}

function isUsable(rawText: string, span: SourceSpanRange): boolean {
  if (!Number.isInteger(span.start) || !Number.isInteger(span.end)) {
    return false
  }
  if (span.start < 0 || span.end > rawText.length || span.start >= span.end) {
    return false
  }
  return span.quote == null || rawText.slice(span.start, span.end) === span.quote
}

export function sourceSegments(rawText: string, spans: SourceSpanRange[]): SourceSegment[] {
  const ordered = [...spans].filter((span) => isUsable(rawText, span)).sort((a, b) => a.start - b.start)
  const segments: SourceSegment[] = []
  let cursor = 0
  for (const span of ordered) {
    if (span.start < cursor) {
      // Overlaps an earlier marked span: keep the earlier one, never mark twice.
      continue
    }
    if (span.start > cursor) {
      segments.push({ text: rawText.slice(cursor, span.start), id: null })
    }
    segments.push({ text: rawText.slice(span.start, span.end), id: span.id })
    cursor = span.end
  }
  if (cursor < rawText.length) {
    segments.push({ text: rawText.slice(cursor), id: null })
  }
  return segments
}
