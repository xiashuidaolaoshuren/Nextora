import type { components } from '../../api/schema'

export type Application = components['schemas']['Application']
export type ApplicationEvent = components['schemas']['ApplicationEvent']
export type ApplicationStatus = components['schemas']['ApplicationStatus']

export type TitleVm = { kind: 'untitled' } | { kind: 'text'; value: string }
export type CvVm = { kind: 'unknown' } | { kind: 'pinned'; id: string }

// Catalog message ids for each status code. The backend sends codes; the page shows these messages.
const STATUS_MESSAGE_IDS = {
  saved: 'applications.status.saved',
  preparing: 'applications.status.preparing',
  applied: 'applications.status.applied',
  interviewing: 'applications.status.interviewing',
  offer: 'applications.status.offer',
  rejected: 'applications.status.rejected',
  withdrawn: 'applications.status.withdrawn',
} as const satisfies Record<ApplicationStatus, string>

export type StatusMessageId = (typeof STATUS_MESSAGE_IDS)[ApplicationStatus]

export function statusMessageId(status: ApplicationStatus): StatusMessageId {
  return STATUS_MESSAGE_IDS[status]
}

export const applicationStatuses: ApplicationStatus[] = [
  'saved',
  'preparing',
  'applied',
  'interviewing',
  'offer',
  'rejected',
  'withdrawn',
]

function nonEmpty(value: string | null | undefined): string | null {
  const trimmed = value?.trim()
  return trimmed ? trimmed : null
}

function titleOf(title: string | null | undefined): TitleVm {
  const value = nonEmpty(title)
  return value ? { kind: 'text', value } : { kind: 'untitled' }
}

export function toApplicationRowVm(app: Application) {
  return {
    id: app.id,
    jobId: app.jobId,
    title: titleOf(app.job.title),
    company: nonEmpty(app.job.hiringCompany),
    status: app.status,
    statusLabelId: statusMessageId(app.status),
    deadline: app.deadline ?? null,
    cv: (app.submittedCvVersionId
      ? { kind: 'pinned', id: app.submittedCvVersionId }
      : { kind: 'unknown' }) as CvVm,
    updatedAt: app.updatedAt,
  }
}

export function toApplicationDetailVm(app: Application) {
  return {
    ...toApplicationRowVm(app),
    statusRevision: app.statusRevision,
    createdAt: app.createdAt,
    appliedAt: app.appliedAt ?? null,
    notes: app.notes || null,
  }
}

export function toEventVm(event: ApplicationEvent) {
  return {
    id: event.id,
    fromLabelId: statusMessageId(event.fromStatus),
    toLabelId: statusMessageId(event.toStatus),
    note: event.note || null,
    occurredAt: event.occurredAt,
    statusRevision: event.statusRevision,
  }
}
