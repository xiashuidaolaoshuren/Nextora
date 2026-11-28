import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { statusMessageId, toApplicationDetailVm, toApplicationRowVm, toEventVm } from './applicationVm'

type Application = components['schemas']['Application']
type ApplicationEvent = components['schemas']['ApplicationEvent']

const job: Application['job'] = {
  id: 'job-1',
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
  hiringCompany: 'Acme',
}

function application(overrides: Partial<Application> = {}): Application {
  return {
    id: 'app-1',
    jobId: 'job-1',
    job,
    status: 'interviewing',
    statusRevision: 2,
    deadline: null,
    notes: null,
    appliedAt: null,
    submittedCvVersionId: null,
    createdAt: '2026-11-01T02:00:00Z',
    updatedAt: '2026-11-12T01:00:00Z',
    ...overrides,
  }
}

describe('application view-models', () => {
  it('maps a status code to its catalog message id', () => {
    expect(statusMessageId('rejected')).toBe('applications.status.rejected')
  })

  it('shows an untitled Job and an unknown CV when none is pinned', () => {
    const row = toApplicationRowVm(application())
    expect(row.title).toEqual({ kind: 'untitled' })
    expect(row.company).toBe('Acme')
    expect(row.statusLabelId).toBe('applications.status.interviewing')
    expect(row.cv).toEqual({ kind: 'unknown' })
  })

  it('shows the Job title when present and the pinned CV when recorded', () => {
    const row = toApplicationRowVm(
      application({ job: { ...job, title: 'Data analyst' }, submittedCvVersionId: 'cv-1' }),
    )
    expect(row.title).toEqual({ kind: 'text', value: 'Data analyst' })
    expect(row.cv).toEqual({ kind: 'pinned', id: 'cv-1' })
  })

  it('keeps an absent deadline and notes as null in the detail view', () => {
    const detail = toApplicationDetailVm(application())
    expect(detail.deadline).toBeNull()
    expect(detail.notes).toBeNull()
    expect(detail.statusRevision).toBe(2)
    expect(detail.appliedAt).toBeNull()
  })

  it('maps an event to actual from and to labels, its time and an optional note', () => {
    const event: ApplicationEvent = {
      id: 'e-1',
      applicationId: 'app-1',
      actionId: 'act-1',
      fromStatus: 'applied',
      toStatus: 'interviewing',
      occurredAt: '2026-11-15T03:02:00Z',
      note: null,
      statusRevision: 2,
    }
    expect(toEventVm(event)).toEqual({
      id: 'e-1',
      fromLabelId: 'applications.status.applied',
      toLabelId: 'applications.status.interviewing',
      note: null,
      occurredAt: '2026-11-15T03:02:00Z',
      statusRevision: 2,
    })
  })
})
