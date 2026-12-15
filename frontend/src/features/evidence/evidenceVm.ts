import type { components } from '../../api/schema'
import type { CvVersion } from '../cvs/useCvVersions'
import { toCvVm } from '../cvs/cvVm'
import type { MessageId } from '../../i18n/messages'

export const KINDS: EvidenceKind[] = ['experience', 'project', 'education', 'skill', 'certification']

export const KIND_TITLE: Record<EvidenceKind, MessageId> = {
  experience: 'evidence.kind.experience',
  project: 'evidence.kind.project',
  education: 'evidence.kind.education',
  skill: 'evidence.kind.skill',
  certification: 'evidence.kind.certification',
}

export type EvidenceItem = components['schemas']['EvidenceItem']
export type EvidenceKind = EvidenceItem['kind']
export type EvidenceStatus = EvidenceItem['status']

// View-model for the Evidence screens. Components receive these, never raw API objects.
export type EvidenceSourceVm =
  | { kind: 'manual' }
  | { kind: 'cv'; name: string }
  | { kind: 'cv_loading' }
  | { kind: 'cv_unavailable' }
  | { kind: 'cv_pending' }
  | { kind: 'cv_deleted' }

export type CvLookup =
  | { kind: 'loading' }
  | { kind: 'error' }
  | { kind: 'loaded'; cvs: CvVersion[] }

export interface EvidenceVm {
  id: string
  kind: EvidenceKind
  title: string
  description: string
  organization: string | null
  startDate: string | null
  endDate: string | null
  status: EvidenceStatus
  source: EvidenceSourceVm
}

// Cached data wins during a background refresh; only a lookup with no usable data is loading or failed.
export function cvLookup(query: { data: CvVersion[] | undefined; isError: boolean }): CvLookup {
  if (query.data !== undefined) {
    return { kind: 'loaded', cvs: query.data }
  }
  return query.isError ? { kind: 'error' } : { kind: 'loading' }
}

// Provenance names the CV only while that CV is available. Pending and deleted CVs show no name.
export function toEvidenceVm(item: EvidenceItem, lookup: CvLookup): EvidenceVm {
  return {
    id: item.id,
    kind: item.kind,
    title: item.title,
    description: item.description,
    organization: item.organization ?? null,
    startDate: item.startDate ?? null,
    endDate: item.endDate ?? null,
    status: item.status,
    source: sourceVm(item, lookup),
  }
}

function sourceVm(item: EvidenceItem, lookup: CvLookup): EvidenceSourceVm {
  if (item.source === 'manual') {
    return { kind: 'manual' }
  }
  if (lookup.kind === 'loading') {
    return { kind: 'cv_loading' }
  }
  if (lookup.kind === 'error') {
    return { kind: 'cv_unavailable' }
  }
  const cv = lookup.cvs.find((candidate) => candidate.id === item.cvVersionId)
  if (!cv) {
    return { kind: 'cv_unavailable' }
  }
  const vm = toCvVm(cv)
  if (vm.kind === 'available') {
    return { kind: 'cv', name: vm.name }
  }
  return vm.kind === 'pending' ? { kind: 'cv_pending' } : { kind: 'cv_deleted' }
}
