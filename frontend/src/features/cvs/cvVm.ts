import type { CvVersion } from './useCvVersions'

// View-models for the CV screens. Components receive these, never raw API objects.
export type CvVm =
  | {
      kind: 'available'
      id: string
      name: string
      label: string | null
      fileName: string
      archived: boolean
      isDefault: boolean
      extractionState: 'ready' | 'low_text' | 'no_text' | 'failed'
      uploadedAt: string
    }
  | { kind: 'pending'; id: string }
  | { kind: 'deleted'; id: string; deletedAt: string }

export function toCvVm(cv: CvVersion): CvVm {
  switch (cv.lifecycle) {
    case 'active':
    case 'archived':
      return {
        kind: 'available',
        id: cv.id,
        name: cv.label?.trim() ? cv.label : cv.fileName,
        label: cv.label,
        fileName: cv.fileName,
        archived: cv.lifecycle === 'archived',
        isDefault: cv.isDefault,
        extractionState: cv.extractionState,
        uploadedAt: cv.createdAt,
      }
    case 'deletion_pending':
      return { kind: 'pending', id: cv.id }
    case 'deleted':
      return { kind: 'deleted', id: cv.id, deletedAt: cv.deletedAt }
  }
}

// How an Application's pinned CV is shown. A deleting or deleted pin never reveals its label.
export type PinLabel =
  | { kind: 'unknown' }
  | { kind: 'loading' }
  | { kind: 'named'; name: string }
  | { kind: 'pending' }
  | { kind: 'deleted' }

export function pinLabel(pinnedId: string | null, list: CvVersion[] | undefined): PinLabel {
  if (pinnedId === null) {
    return { kind: 'unknown' }
  }
  if (!list) {
    return { kind: 'loading' }
  }
  const vm = list.find((cv) => cv.id === pinnedId)
  const mapped = vm ? toCvVm(vm) : null
  if (mapped?.kind === 'available') {
    return { kind: 'named', name: mapped.name }
  }
  if (mapped?.kind === 'pending') {
    return { kind: 'pending' }
  }
  return { kind: 'deleted' }
}

// Low or no extracted text: keep the file, skip suggestions, and point to manual Evidence instead.
export function needsManualEvidence(cv: CvVersion): boolean {
  return cv.lifecycle === 'active' || cv.lifecycle === 'archived'
    ? cv.extractionState === 'low_text' || cv.extractionState === 'no_text'
    : false
}
