import type { components } from '../../api/schema'
import type { CvVersion } from '../cvs/useCvVersions'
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
  | { kind: 'cv_unavailable' }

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

// Provenance names the CV only while that CV is available. A pending or deleted CV shows no name.
export function toEvidenceVm(item: EvidenceItem, cvs: CvVersion[] | undefined): EvidenceVm {
  return {
    id: item.id,
    kind: item.kind,
    title: item.title,
    description: item.description,
    organization: item.organization ?? null,
    startDate: item.startDate ?? null,
    endDate: item.endDate ?? null,
    status: item.status,
    source: sourceVm(item, cvs),
  }
}

function sourceVm(item: EvidenceItem, cvs: CvVersion[] | undefined): EvidenceSourceVm {
  if (item.source === 'manual') {
    return { kind: 'manual' }
  }
  const cv = cvs?.find((candidate) => candidate.id === item.cvVersionId)
  if (cv && (cv.lifecycle === 'active' || cv.lifecycle === 'archived')) {
    return { kind: 'cv', name: cv.label ?? cv.fileName }
  }
  return { kind: 'cv_unavailable' }
}
