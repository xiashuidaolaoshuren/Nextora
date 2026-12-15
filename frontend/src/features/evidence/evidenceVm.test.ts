import { describe, expect, it } from 'vitest'
import type { CvVersion } from '../cvs/useCvVersions'
import { cvLookup, toEvidenceVm } from './evidenceVm'

const cv: CvVersion = {
  id: 'cv-1',
  lifecycle: 'active',
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  label: 'Backend 2026',
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

const item = {
  id: 'ev-1',
  kind: 'experience' as const,
  title: 'Data intern',
  description: 'Worked on dashboards.',
  organization: null,
  startDate: null,
  endDate: null,
  source: 'cv_import' as const,
  cvVersionId: 'cv-1',
  status: 'suggested' as const,
}

describe('Evidence CV lookup', () => {
  it('keeps cached CV names while a background refresh is fetching or has failed', () => {
    const lookup = cvLookup({ data: [cv], isError: true })

    expect(lookup).toEqual({ kind: 'loaded', cvs: [cv] })
    expect(toEvidenceVm(item, lookup).source).toEqual({ kind: 'cv', name: 'Backend 2026' })
  })

  it('does not treat a failed lookup with no cached data as a deleted CV', () => {
    expect(toEvidenceVm(item, cvLookup({ data: undefined, isError: true })).source).toEqual({
      kind: 'cv_unavailable',
    })
    expect(toEvidenceVm(item, cvLookup({ data: undefined, isError: false })).source).toEqual({
      kind: 'cv_loading',
    })
  })
})
