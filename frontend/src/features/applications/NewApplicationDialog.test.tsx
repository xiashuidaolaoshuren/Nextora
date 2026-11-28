import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { NewApplicationDialog } from './NewApplicationDialog'

const JOB_ID = '11111111-1111-4111-8111-111111111111'
const APP_ID = '22222222-2222-4222-8222-222222222222'

const job = {
  id: JOB_ID,
  title: 'Data analyst',
  hiringCompany: 'Acme',
  deadline: '2026-12-01',
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
}

describe('NewApplicationDialog', () => {
  it('creates an attempt for the chosen Job, with its deadline prefilled, and sends notes only when set', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [job] }))
    api.on('POST', '/applications', () => ({
      status: 201,
      body: { id: APP_ID, jobId: JOB_ID, status: 'saved', statusRevision: 0 },
    }))

    renderAt(<NewApplicationDialog open onClose={() => {}} />)

    const dialog = await screen.findByRole('dialog', { name: 'New application' })
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Job' })).toHaveValue(JOB_ID))
    expect(screen.getByLabelText('Application deadline')).toHaveValue('2026-12-01')

    fireEvent.change(screen.getByLabelText('Notes (optional)'), { target: { value: 'Via referral' } })
    fireEvent.click(screen.getByRole('button', { name: 'Create' }))

    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1))
    expect(api.requests.find((r) => r.method === 'POST')?.body).toEqual({
      jobId: JOB_ID,
      deadline: '2026-12-01',
      notes: 'Via referral',
    })
    await waitFor(() => expect(dialog).not.toHaveAttribute('open'))
  })

  it('omits the deadline and notes when they are left blank', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [{ ...job, deadline: undefined }] }))
    api.on('POST', '/applications', () => ({
      status: 201,
      body: { id: APP_ID, jobId: JOB_ID, status: 'saved', statusRevision: 0 },
    }))

    renderAt(<NewApplicationDialog open onClose={() => {}} />)
    await screen.findByRole('dialog', { name: 'New application' })
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Job' })).toHaveValue(JOB_ID))

    fireEvent.click(screen.getByRole('button', { name: 'Create' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1))

    expect(api.requests.find((r) => r.method === 'POST')?.body).toEqual({ jobId: JOB_ID })
  })

  it('shows the cataloged not-found message and keeps the dialog open when the Job is gone', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [job] }))
    api.on('POST', '/applications', () => ({
      status: 404,
      body: { code: 'NOT_FOUND', title: 'Not Found', status: 404 },
    }))

    renderAt(<NewApplicationDialog open onClose={() => {}} />)
    await screen.findByRole('dialog', { name: 'New application' })
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Job' })).toHaveValue(JOB_ID))
    fireEvent.click(screen.getByRole('button', { name: 'Create' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('That record could not be found.')
    expect(screen.getByRole('dialog', { name: 'New application' })).toHaveAttribute('open')
  })
})
