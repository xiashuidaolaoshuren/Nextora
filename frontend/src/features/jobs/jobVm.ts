import type { components } from '../../api/schema'
import type { FitStateVm } from '../matching/fitVm'

export type JobSummary = components['schemas']['JobSummary']
export type Job = components['schemas']['Job']

export type TitleVm = { kind: 'untitled' } | { kind: 'text'; value: string }

export interface JobRowVm {
  id: string
  title: TitleVm
  company: string | null
  posterVia: string | null
  salary: { min: number | null; max: number | null } | null
  deadline: string | null
  status: string
  eligibility: { conflictCount: number; unknownCount: number; assessmentDate: string } | null
  // The list shows the stored fit state only; a check is never started from the list.
  fit: FitStateVm | null
}

export interface JobRequirementVm {
  id: string
  text: string
  mustHave: boolean
  origin: string
}

export type JobReviewVm = components['schemas']['JobReview']

export interface FieldReviewVm {
  state: string
  reasonCode: string | null
  quoteStatus: string
  quote: string | null
  span: { start: number; end: number } | null
}

export interface FieldVm {
  origin: string | null
  review: FieldReviewVm | null
}

// Scalar Job fields in display order. Poster and Hiring Company are separate rows.
export const JOB_FIELD_KEYS = [
  'title',
  'hiringCompany',
  'posterName',
  'posterType',
  'district',
  'workMode',
  'salary',
  'deadline',
  'employmentType',
  'experienceLevel',
] as const

export interface JobDetailVm {
  id: string
  title: TitleVm
  company: string | null
  originalText: string | null
  sourceUrl: string | null
  fieldOrigins: Record<string, string>
  fields: Record<string, FieldVm>
  requirements: JobRequirementVm[]
}

function titleOf(value: string | undefined): TitleVm {
  return value && value.trim() !== '' ? { kind: 'text', value } : { kind: 'untitled' }
}

function nonEmpty(value: string | undefined | null): string | null {
  return value && value.trim() !== '' ? value : null
}

function salaryOf(min: number | undefined, max: number | undefined): { min: number | null; max: number | null } | null {
  if (min === undefined && max === undefined) {
    return null
  }
  return { min: min ?? null, max: max ?? null }
}

export function toJobRowVm(job: JobSummary): JobRowVm {
  const company = nonEmpty(job.hiringCompany)
  const poster = nonEmpty(job.posterName)
  return {
    id: job.id,
    title: titleOf(job.title),
    company,
    posterVia: poster !== null && poster !== company ? poster : null,
    salary: salaryOf(job.salaryMinHkdMonthly, job.salaryMaxHkdMonthly),
    deadline: job.deadline ?? null,
    status: job.status,
    eligibility: eligibilityOf(job),
    fit: fitOf(job),
  }
}

const FIT_STATES: Record<string, FitStateVm> = {
  not_run: 'notRun',
  current: 'current',
  stale: 'stale',
  unable_to_assess: 'unable',
  missing_inputs: 'missingInputs',
}

function fitOf(job: JobSummary): JobRowVm['fit'] {
  const state = (job as JobSummary & { fitSummary?: { state: string } }).fitSummary?.state
  return state === undefined ? null : (FIT_STATES[state] ?? null)
}

// Counts from the server's list summary. Absent on older responses, so the cell then shows nothing.
function eligibilityOf(job: JobSummary): JobRowVm['eligibility'] {
  const summary = (
    job as JobSummary & {
      eligibilitySummary?: { conflictCount: number; unknownCount: number; assessmentDate: string }
    }
  ).eligibilitySummary
  return summary
    ? { conflictCount: summary.conflictCount, unknownCount: summary.unknownCount, assessmentDate: summary.assessmentDate }
    : null
}

function fieldsOf(job: Job): Record<string, FieldVm> {
  const origins = job.fieldOrigins ?? {}
  const reviews = job.reviews ?? []
  const fields: Record<string, FieldVm> = {}
  for (const key of JOB_FIELD_KEYS) {
    const review = reviews.find((r) => r.field === key)
    fields[key] = {
      origin: origins[key] ?? null,
      review: review
        ? {
            state: review.reviewState,
            reasonCode: review.reasonCode ?? null,
            quoteStatus: review.quoteStatus,
            quote: review.quote ?? null,
            span: review.span ?? null,
          }
        : null,
    }
  }
  return fields
}

export function toJobDetailVm(job: Job): JobDetailVm {
  return {
    id: job.id,
    title: titleOf(job.title),
    company: nonEmpty(job.hiringCompany),
    originalText: job.rawText ?? null,
    sourceUrl: nonEmpty(job.sourceUrl),
    fieldOrigins: { ...(job.fieldOrigins ?? {}) },
    fields: fieldsOf(job),
    requirements: (job.requirements ?? []).map((r) => ({
      id: r.id,
      text: r.text,
      mustHave: r.priority === 'must_have',
      origin: r.origin,
    })),
  }
}
