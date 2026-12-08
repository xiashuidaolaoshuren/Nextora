import type { components } from '../../api/schema'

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
}

export interface JobRequirementVm {
  id: string
  text: string
  mustHave: boolean
  origin: string
}

export interface JobDetailVm {
  id: string
  title: TitleVm
  company: string | null
  originalText: string | null
  sourceUrl: string | null
  fieldOrigins: Record<string, string>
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
  }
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

export function toJobDetailVm(job: Job): JobDetailVm {
  return {
    id: job.id,
    title: titleOf(job.title),
    company: nonEmpty(job.hiringCompany),
    originalText: job.rawText ?? null,
    sourceUrl: nonEmpty(job.sourceUrl),
    fieldOrigins: { ...(job.fieldOrigins ?? {}) },
    requirements: (job.requirements ?? []).map((r) => ({
      id: r.id,
      text: r.text,
      mustHave: r.priority === 'must_have',
      origin: r.origin,
    })),
  }
}
