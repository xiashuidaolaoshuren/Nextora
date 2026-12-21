import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { toFitVm } from './fitVm'

type FitView = components['schemas']['FitView']
type JobRequirement = components['schemas']['JobRequirement']

const REQ_MUST = '11111111-1111-4111-8111-111111111111'
const REQ_NICE = '22222222-2222-4222-8222-222222222222'
const REQ_TRANS = '33333333-3333-4333-8333-333333333333'
const EV_A = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const EV_B = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
const OTHER_EV = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'

const requirements = [
  { id: REQ_NICE, text: 'Excel', priority: 'nice_to_have', origin: 'manual' },
  { id: REQ_MUST, text: 'SQL', priority: 'must_have', origin: 'manual' },
  { id: REQ_TRANS, text: 'Data pipelines', priority: 'must_have', origin: 'manual' },
] as JobRequirement[]

const inputRevision = { jobRequirementsRevision: 3, confirmedEvidenceRevision: 7 }

function current(mappings: FitView['mappings']): FitView {
  return { state: 'current', refreshing: false, inputRevision, refreshSequence: 2, computedAt: '2026-12-19T10:00:00Z', mappings }
}

describe('toFitVm rows', () => {
  it('groups requirements by priority, in the Job order of each group, whatever order the server sent', () => {
    const vm = toFitVm(
      current([
        { requirementId: REQ_NICE, support: 'none', evidenceIds: [] },
        { requirementId: REQ_TRANS, support: 'transferable', evidenceIds: [EV_B] },
        { requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A] },
      ]),
      requirements,
      new Map([
        [EV_A, 'Built SQL reports'],
        [EV_B, 'Ran ETL jobs'],
      ]),
    )

    expect(vm.must.map((row) => [row.text, row.support])).toEqual([
      ['SQL', 'direct'],
      ['Data pipelines', 'transferable'],
    ])
    expect(vm.nice.map((row) => [row.text, row.support])).toEqual([['Excel', 'none']])
  })
})

describe('toFitVm support and reasons', () => {
  it('keeps unable_to_assess with a coded reason, separate from a real none, and falls back for unknown codes', () => {
    const vm = toFitVm(
      current([
        { requirementId: REQ_MUST, support: 'unable_to_assess', evidenceIds: [], reasonCode: 'FIT_CITATION_INVALID' },
        { requirementId: REQ_TRANS, support: 'none', evidenceIds: [] },
        { requirementId: REQ_NICE, support: 'unable_to_assess', evidenceIds: [], reasonCode: 'SOMETHING_NEW' },
      ]),
      requirements,
    )

    expect(vm.must[0]).toMatchObject({ support: 'unable_to_assess', reasonId: 'fit.reason.FIT_CITATION_INVALID' })
    expect(vm.must[1]).toMatchObject({ support: 'none' })
    expect(vm.must[1].reasonId).toBeUndefined()
    expect(vm.nice[0]).toMatchObject({ support: 'unable_to_assess', reasonId: 'fit.reason.unrecognized' })
  })
})

describe('toFitVm view state', () => {
  const base = { refreshing: false, inputRevision, refreshSequence: 2, computedAt: '2026-12-19T10:00:00Z' } as const
  const withSupport: FitView['mappings'] = [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_A] }]

  it('shows no main rows for a stale result, and says which input changed', () => {
    const vm = toFitVm(
      { ...base, state: 'stale', reasonCode: 'FIT_EVIDENCE_CHANGED', mappings: withSupport },
      requirements,
    )
    expect(vm).toMatchObject({ state: 'stale', changed: 'evidence', reasonId: 'fit.reason.FIT_EVIDENCE_CHANGED' })
    expect(vm.must).toEqual([])
    expect(vm.nice).toEqual([])
  })

  it('maps a changed requirement pair to both', () => {
    const vm = toFitVm({ ...base, state: 'stale', reasonCode: 'FIT_INPUTS_CHANGED', mappings: [] }, requirements)
    expect(vm).toMatchObject({ state: 'stale', changed: 'both' })
  })

  it('reports not-run and missing inputs without rows', () => {
    const notRun = toFitVm({ ...base, state: 'not_run', mappings: [] }, requirements)
    expect(notRun).toMatchObject({ state: 'notRun', refreshing: false })
    const missing = toFitVm(
      { ...base, state: 'unable_to_assess', reasonCode: 'FIT_REQUIREMENTS_MISSING', mappings: [] },
      requirements,
    )
    expect(missing).toMatchObject({ state: 'missingInputs', reasonId: 'fit.reason.FIT_REQUIREMENTS_MISSING' })
  })

  it('keeps refreshing separate from the settled state and shows no rows during a refresh', () => {
    const vm = toFitVm({ ...base, refreshing: true, state: 'current', mappings: [] }, requirements)
    expect(vm).toMatchObject({ state: 'current', refreshing: true })
    expect(vm.must).toEqual([])
  })
})

describe('toFitVm previous result', () => {
  const failed: FitView = {
    state: 'unable_to_assess',
    reasonCode: 'FIT_PROVIDER_FAILED',
    refreshing: false,
    inputRevision,
    refreshSequence: 3,
    computedAt: '2026-12-20T09:00:00Z',
    mappings: [],
  }
  const previous = {
    computedAt: '2026-12-19T10:00:00Z',
    inputRevision,
    refreshSequence: 2,
    mappings: [{ requirementId: REQ_MUST, support: 'direct' as const, evidenceIds: [EV_A] }],
  }

  it('offers the same-revision previous result as a separate, dated set of rows', () => {
    const vm = toFitVm({ ...failed, previous }, requirements)
    expect(vm.state).toBe('unable')
    expect(vm.must).toEqual([])
    expect(vm.previous).toEqual({
      computedAt: '2026-12-19T10:00:00Z',
      must: [{ requirementId: REQ_MUST, text: 'SQL', support: 'direct', citations: [{ evidenceId: EV_A, title: undefined }] }],
      nice: [],
    })
  })

  it('groups previous rows by priority, Must-have before Nice-to-have', () => {
    const mixed = {
      ...previous,
      mappings: [
        { requirementId: REQ_NICE, support: 'none' as const, evidenceIds: [] },
        { requirementId: REQ_MUST, support: 'direct' as const, evidenceIds: [EV_A] },
      ],
    }
    const vm = toFitVm({ ...failed, previous: mixed }, requirements)
    expect(vm.previous?.must.map((row) => row.text)).toEqual(['SQL'])
    expect(vm.previous?.nice.map((row) => row.text)).toEqual(['Excel'])
  })

  it('drops a previous result whose input revision no longer matches', () => {
    const otherRevision = { ...previous, inputRevision: { jobRequirementsRevision: 4, confirmedEvidenceRevision: 7 } }
    const vm = toFitVm({ ...failed, previous: otherRevision }, requirements)
    expect(vm.previous).toBeUndefined()
  })
})

describe('toFitVm citations', () => {
  it('attaches cited Evidence with its title, in the order the server cited them, and keeps unknown IDs without a title', () => {
    const vm = toFitVm(
      {
        state: 'current',
        refreshing: false,
        inputRevision,
        refreshSequence: 2,
        computedAt: '2026-12-19T10:00:00Z',
        mappings: [{ requirementId: REQ_MUST, support: 'direct', evidenceIds: [EV_B, EV_A, OTHER_EV] }],
      },
      requirements,
      new Map([
        [EV_A, 'Built SQL reports'],
        [EV_B, 'Ran ETL jobs'],
      ]),
    )

    expect(vm.must[0].citations).toEqual([
      { evidenceId: EV_B, title: 'Ran ETL jobs' },
      { evidenceId: EV_A, title: 'Built SQL reports' },
      { evidenceId: OTHER_EV, title: undefined },
    ])
  })
})
