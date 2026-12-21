import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'

type FitView = components['schemas']['FitView']
type FitMapping = components['schemas']['FitMapping']
type JobRequirement = components['schemas']['JobRequirement']

export type SupportVm = FitMapping['support']

// Reason codes the panel has copy for. Each key is written out so the catalog check can see it is used.
const REASON_IDS = {
  FIT_CITATION_INVALID: 'fit.reason.FIT_CITATION_INVALID',
  FIT_SUPPORT_INVALID: 'fit.reason.FIT_SUPPORT_INVALID',
  FIT_MAPPING_MISSING: 'fit.reason.FIT_MAPPING_MISSING',
  FIT_MAPPING_AMBIGUOUS: 'fit.reason.FIT_MAPPING_AMBIGUOUS',
  FIT_NOTE_INVALID: 'fit.reason.FIT_NOTE_INVALID',
  FIT_MAPPING_INVALID: 'fit.reason.FIT_MAPPING_INVALID',
  FIT_PROVIDER_FAILED: 'fit.reason.FIT_PROVIDER_FAILED',
  FIT_INTERRUPTED: 'fit.reason.FIT_INTERRUPTED',
  FIT_REQUIREMENTS_MISSING: 'fit.reason.FIT_REQUIREMENTS_MISSING',
  FIT_EVIDENCE_MISSING: 'fit.reason.FIT_EVIDENCE_MISSING',
  FIT_REQUIREMENTS_CHANGED: 'fit.reason.FIT_REQUIREMENTS_CHANGED',
  FIT_EVIDENCE_CHANGED: 'fit.reason.FIT_EVIDENCE_CHANGED',
  FIT_INPUTS_CHANGED: 'fit.reason.FIT_INPUTS_CHANGED',
} as const satisfies Record<string, MessageId>

// Unknown codes get the generic message, never the raw code.
function reasonIdOf(code: string | undefined): MessageId | undefined {
  if (code === undefined) {
    return undefined
  }
  return Object.hasOwn(REASON_IDS, code) ? REASON_IDS[code as keyof typeof REASON_IDS] : 'fit.reason.unrecognized'
}

// A cited Evidence Item. Its title is missing when the Candidate's Evidence list no longer has it.
export interface CitationVm {
  evidenceId: string
  title: string | undefined
}

export interface FitRowVm {
  requirementId: string
  text: string
  support: SupportVm
  citations: CitationVm[]
  // The provider's short note, shown as plain text. It is never parsed for judgments.
  note?: string
  // Only an unable_to_assess row carries a reason; a none row is a real result.
  reasonId?: MessageId
}

export type FitStateVm = 'notRun' | 'current' | 'stale' | 'unable' | 'missingInputs'

// A previous result is dated and kept apart from current rows. It is offered only for the same input revision.
export interface PreviousVm {
  computedAt: string
  must: FitRowVm[]
  nice: FitRowVm[]
}

export interface FitVm {
  state: FitStateVm
  // Separate from the settled state: a refresh is running and the settled rows are not offered as current.
  refreshing: boolean
  reasonId?: MessageId
  changed?: 'requirements' | 'evidence' | 'both'
  previous?: PreviousVm
  must: FitRowVm[]
  nice: FitRowVm[]
}

const MISSING_INPUT_CODES = new Set(['FIT_REQUIREMENTS_MISSING', 'FIT_EVIDENCE_MISSING'])

function stateOf(fit: FitView): FitStateVm {
  if (fit.state === 'not_run') {
    return 'notRun'
  }
  if (fit.state === 'stale') {
    return 'stale'
  }
  if (fit.state === 'current') {
    return 'current'
  }
  return MISSING_INPUT_CODES.has(fit.reasonCode ?? '') ? 'missingInputs' : 'unable'
}

function changedOf(code: string | undefined): FitVm['changed'] {
  if (code === 'FIT_REQUIREMENTS_CHANGED') {
    return 'requirements'
  }
  if (code === 'FIT_EVIDENCE_CHANGED') {
    return 'evidence'
  }
  return code === 'FIT_INPUTS_CHANGED' ? 'both' : undefined
}

// Pairs follow the Job's requirement order, never the order the server sent.
function rowsOf(mappings: FitMapping[], requirements: JobRequirement[]): Pair[] {
  return requirements.flatMap((requirement) => {
    const mapping = mappings.find((item) => item.requirementId === requirement.id)
    return mapping ? [{ requirement, mapping }] : []
  })
}

function sameRevision(a: FitView['inputRevision'], b: FitView['inputRevision']): boolean {
  return a.jobRequirementsRevision === b.jobRequirementsRevision && a.confirmedEvidenceRevision === b.confirmedEvidenceRevision
}

type Pair = { requirement: JobRequirement; mapping: FitMapping }

// Current and previous rows share this split. Pairs keep the Job's requirement order inside each group.
function groupByPriority<T>(pairs: Pair[], toRow: (pair: Pair) => T): { must: T[]; nice: T[] } {
  return {
    must: pairs.filter((pair) => pair.requirement.priority === 'must_have').map(toRow),
    nice: pairs.filter((pair) => pair.requirement.priority === 'nice_to_have').map(toRow),
  }
}

export function toFitVm(
  fit: FitView,
  requirements: JobRequirement[],
  evidenceTitles: ReadonlyMap<string, string> = new Map(),
): FitVm {
  const state = stateOf(fit)
  const refreshing = fit.refreshing
  // Only a settled current or unable result shows rows. A stale, refreshing or not-run view shows none.
  const showRows = !refreshing && (state === 'current' || state === 'unable')
  const pairs = rowsOf(showRows ? fit.mappings : [], requirements)
  const rowOf = ({ requirement, mapping }: Pair): FitRowVm => ({
    requirementId: requirement.id,
    text: requirement.text,
    support: mapping.support,
    citations: mapping.evidenceIds.map((evidenceId) => ({ evidenceId, title: evidenceTitles.get(evidenceId) })),
    ...(mapping.note ? { note: mapping.note } : {}),
    ...(mapping.support === 'unable_to_assess' ? { reasonId: reasonIdOf(mapping.reasonCode) } : {}),
  })
  const previous =
    fit.previous && sameRevision(fit.previous.inputRevision, fit.inputRevision)
      ? {
          computedAt: fit.previous.computedAt,
          ...groupByPriority(rowsOf(fit.previous.mappings, requirements), rowOf),
        }
      : undefined
  return {
    state,
    refreshing,
    reasonId: reasonIdOf(fit.reasonCode),
    changed: state === 'stale' ? changedOf(fit.reasonCode) : undefined,
    previous,
    ...groupByPriority(pairs, rowOf),
  }
}
