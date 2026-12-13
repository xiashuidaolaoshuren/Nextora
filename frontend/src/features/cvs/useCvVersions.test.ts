import { describe, expect, it } from 'vitest'
import { cvListRefetchInterval, type CvVersion } from './useCvVersions'

const active: CvVersion = {
  id: 'cv-1',
  lifecycle: 'active',
  fileName: 'cv.pdf',
  contentType: 'application/pdf',
  label: null,
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}
const pending: CvVersion = { id: 'cv-2', lifecycle: 'deletion_pending' }
const deleted: CvVersion = { id: 'cv-3', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' }

describe('cvListRefetchInterval', () => {
  it('polls while any CV is pending deletion', () => {
    expect(cvListRefetchInterval([active, pending])).toBe(3000)
  })

  it('does not poll when nothing is pending', () => {
    expect(cvListRefetchInterval([active, deleted])).toBe(false)
  })

  it('does not poll before the list has loaded', () => {
    expect(cvListRefetchInterval(undefined)).toBe(false)
  })
})
