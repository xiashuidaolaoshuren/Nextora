import { describe, expect, it } from 'vitest'
import type { CvVersion } from './useCvVersions'
import { needsManualEvidence, pinLabel, toCvVm } from './cvVm'

type AvailableCv = Extract<CvVersion, { fileName: string }>

const available = (over: Partial<AvailableCv> = {}): CvVersion => ({
  id: 'cv-1',
  lifecycle: 'active',
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  label: null,
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  ...over,
})

describe('toCvVm', () => {
  it('shows the label when one is set, else the file name', () => {
    expect(toCvVm(available({ label: 'Backend 2026' }))).toMatchObject({ kind: 'available', name: 'Backend 2026' })
    expect(toCvVm(available())).toMatchObject({ kind: 'available', name: 'resume.pdf' })
  })

  it('keeps archived and default state separate', () => {
    expect(toCvVm(available({ lifecycle: 'archived', isDefault: false }))).toMatchObject({
      kind: 'available',
      archived: true,
      isDefault: false,
    })
  })

  it('maps pending and deleted markers without any label or file name', () => {
    expect(toCvVm({ id: 'cv-2', lifecycle: 'deletion_pending' })).toEqual({ kind: 'pending', id: 'cv-2' })
    expect(toCvVm({ id: 'cv-3', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' })).toEqual({
      kind: 'deleted',
      id: 'cv-3',
      deletedAt: '2026-12-01T00:00:00Z',
    })
  })
})

describe('pinLabel', () => {
  const list: CvVersion[] = [
    available({ id: 'cv-1', label: 'Backend' }),
    { id: 'cv-2', lifecycle: 'deletion_pending' },
    { id: 'cv-3', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' },
  ]

  it('is unknown when no CV is recorded', () => {
    expect(pinLabel(null, list)).toEqual({ kind: 'unknown' })
  })

  it('names an available pin by its label', () => {
    expect(pinLabel('cv-1', list)).toEqual({ kind: 'named', name: 'Backend' })
  })

  it('reports a deleting or deleted pin without a name', () => {
    expect(pinLabel('cv-2', list)).toEqual({ kind: 'pending' })
    expect(pinLabel('cv-3', list)).toEqual({ kind: 'deleted' })
  })

  it('reports loading while the list is not known yet', () => {
    expect(pinLabel('cv-1', undefined)).toEqual({ kind: 'loading' })
  })
})

describe('needsManualEvidence', () => {
  it('points to manual Evidence for any CV without ready extracted text', () => {
    expect(needsManualEvidence(available({ extractionState: 'low_text' }))).toBe(true)
    expect(needsManualEvidence(available({ extractionState: 'no_text' }))).toBe(true)
    expect(needsManualEvidence(available({ extractionState: 'failed' }))).toBe(true)
    expect(needsManualEvidence(available({ extractionState: 'ready' }))).toBe(false)
  })
})
