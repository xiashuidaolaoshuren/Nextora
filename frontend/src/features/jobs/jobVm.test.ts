import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { toJobDetailVm, toJobRowVm } from './jobVm'

type JobSummary = components['schemas']['JobSummary']
type Job = components['schemas']['Job']

const base: JobSummary = {
  id: '11111111-1111-4111-8111-111111111111',
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
}

describe('toJobRowVm', () => {
  it('marks a Job with no title as untitled instead of showing an empty heading', () => {
    expect(toJobRowVm(base).title).toEqual({ kind: 'untitled' })
  })

  it('keeps a real title and company without a poster line when the poster matches', () => {
    const vm = toJobRowVm({ ...base, title: 'Analyst', hiringCompany: 'Acme', posterName: 'Acme' })
    expect(vm.title).toEqual({ kind: 'text', value: 'Analyst' })
    expect(vm.company).toBe('Acme')
    expect(vm.posterVia).toBeNull()
  })

  it('shows the poster only when it differs from the hiring company', () => {
    const vm = toJobRowVm({ ...base, title: 'Analyst', hiringCompany: 'Acme', posterName: 'Talent Co' })
    expect(vm.posterVia).toBe('Talent Co')
  })

  it('maps a salary range to explicit monthly HKD numbers and null when absent', () => {
    expect(toJobRowVm({ ...base, salaryMinHkdMonthly: 20000, salaryMaxHkdMonthly: 30000 }).salary).toEqual({
      min: 20000,
      max: 30000,
    })
    expect(toJobRowVm(base).salary).toBeNull()
  })

  it('keeps a missing deadline null so it sorts last rather than being guessed', () => {
    expect(toJobRowVm(base).deadline).toBeNull()
    expect(toJobRowVm({ ...base, deadline: '2026-12-01' }).deadline).toBe('2026-12-01')
  })
})

describe('toJobDetailVm', () => {
  const job: Job = {
    ...base,
    title: 'Analyst',
    rawText: 'Line one\n\n  Indented line',
    sourceUrl: 'https://example.test/job',
    fieldOrigins: { title: 'manual' },
    requirementsRevision: 1,
    requirements: [{ id: '22222222-2222-4222-8222-222222222222', text: 'SQL', priority: 'must_have', origin: 'manual' }],
    languageRequirements: [],
  }

  it('keeps the original text and source link exactly as saved', () => {
    const vm = toJobDetailVm(job)
    expect(vm.originalText).toBe('Line one\n\n  Indented line')
    expect(vm.sourceUrl).toBe('https://example.test/job')
  })

  it('reports no original text when the Job was entered manually', () => {
    expect(toJobDetailVm({ ...job, rawText: undefined }).originalText).toBeNull()
  })

  it('maps requirement priority codes to must-have and nice-to-have booleans', () => {
    const vm = toJobDetailVm(job)
    expect(vm.requirements).toEqual([
      { id: '22222222-2222-4222-8222-222222222222', text: 'SQL', mustHave: true, origin: 'manual' },
    ])
  })

  it('reports a field origin as manual only when the server recorded one', () => {
    const vm = toJobDetailVm(job)
    expect(vm.fieldOrigins.title).toBe('manual')
    expect(vm.fieldOrigins.hiringCompany).toBeUndefined()
  })
})

describe('toJobDetailVm field rows', () => {
  it('keeps Poster and Hiring Company separate, with origin and the review of each field', () => {
    const job = {
      id: '22222222-2222-4222-8222-222222222222',
      status: 'needs_review',
      createdAt: '2026-11-20T08:00:00Z',
      updatedAt: '2026-11-20T08:00:00Z',
      rawText: 'Harbourline Bank hires through a recruiter.',
      hiringCompany: 'Harbourline Bank',
      posterName: 'TalentBridge',
      fieldOrigins: { hiringCompany: 'extracted', posterName: 'extracted', posterType: 'user_edited' },
      reviews: [
        {
          field: 'posterType',
          origin: 'extracted',
          reviewState: 'needs_review',
          quoteStatus: 'unverified',
          quote: 'through a recruiter',
          span: null,
          reasonCode: 'AMBIGUOUS_ATTRIBUTION',
          itemId: null,
        },
      ],
      requirements: [],
    } as unknown as Job

    const vm = toJobDetailVm(job)

    expect(vm.fields.hiringCompany).toEqual({ origin: 'extracted', review: null })
    expect(vm.fields.posterName).toEqual({ origin: 'extracted', review: null })
    expect(vm.fields.posterType).toEqual({
      origin: 'user_edited',
      review: {
        state: 'needs_review',
        reasonCode: 'AMBIGUOUS_ATTRIBUTION',
        quoteStatus: 'unverified',
        quote: 'through a recruiter',
        span: null,
      },
    })
  })
})
