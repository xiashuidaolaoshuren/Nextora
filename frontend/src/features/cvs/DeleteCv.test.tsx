import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { CVsPage } from './CVsPage'

const row = {
  id: 'cv-1',
  lifecycle: 'active',
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  label: 'Backend 2026',
  parentVersionId: null,
  extractionState: 'ready',
  isDefault: false,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

function mount(api: ReturnType<typeof installMockApi>) {
  api.on('GET', '/cv-versions', () => ({ body: [row] }))
  api.on('GET', '/applications', () => ({
    body: [{ id: 'app-1', submittedCvVersionId: 'cv-1' }, { id: 'app-2', submittedCvVersionId: null }],
  }))
  api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
  api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
  renderAt(<CVsPage />, { path: '/cvs' })
}

describe('permanent CV deletion', () => {
  it('names a blank-labelled CV by its file name, so the confirmation cannot be skipped', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [{ ...row, label: '   ' }] }))
    api.on('GET', '/applications', () => ({ body: [] }))
    renderAt(<CVsPage />, { path: '/cvs' })

    fireEvent.click(await screen.findByRole('button', { name: 'Delete permanently…' }))
    const dialog = await screen.findByRole('dialog', { name: /delete "resume\.pdf" permanently/i })
    const confirm = screen.getByRole('button', { name: 'Delete permanently' })
    expect(confirm).toBeDisabled()
    fireEvent.change(screen.getByLabelText('Type the CV name to confirm'), { target: { value: '   ' } })
    expect(confirm).toBeDisabled()
    fireEvent.change(screen.getByLabelText('Type the CV name to confirm'), { target: { value: 'resume.pdf' } })
    expect(confirm).toBeEnabled()
    expect(dialog).toBeInTheDocument()
  })

  it('explains the loss, requires the typed name, then sends a confirmed DELETE', async () => {
    const api = installMockApi()
    mount(api)
    api.on('DELETE', '/cv-versions/cv-1', () => ({
      status: 202,
      body: { id: 'cv-1', lifecycle: 'deletion_pending' },
    }))

    fireEvent.click(await screen.findByRole('button', { name: 'Delete permanently…' }))
    const dialog = await screen.findByRole('dialog', { name: /delete "backend 2026" permanently/i })
    expect(dialog).toHaveTextContent('The CV file and its text are removed from this computer.')
    expect(dialog).toHaveTextContent('Evidence you already confirmed from it is kept.')
    // The pinned count comes from the applications list, which loads after the dialog opens.
    await waitFor(() => expect(dialog).toHaveTextContent('1 application pinned this version will show "Deleted CV".'))

    const confirm = screen.getByRole('button', { name: 'Delete permanently' })
    expect(confirm).toBeDisabled()
    fireEvent.change(screen.getByLabelText('Type the CV name to confirm'), { target: { value: 'Backend 2026' } })
    expect(confirm).toBeEnabled()
    fireEvent.click(confirm)

    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'DELETE' && r.path === '/cv-versions/cv-1')).toBe(true)
    })
    const issued = api.requests.find((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(issued?.body).toEqual({
      purpose: 'cv_delete',
      resourceId: 'cv-1',
      actionId: expect.any(String),
      intent: {},
    })
    const deleteRequest = api.requests.find((r) => r.method === 'DELETE')
    expect(deleteRequest?.headers.get('x-confirmation-token')).toBe('token-1')
    expect(deleteRequest?.headers.get('x-action-id')).toBe((issued?.body as { actionId: string }).actionId)
  })

  it('shows a pending marker immediately after acceptance and keeps polling when refresh fails', async () => {
    const api = installMockApi()
    const other = { ...row, id: 'cv-2', label: 'Second CV' }
    let phase: 'initial' | 'failing' | 'deleted' = 'initial'
    api.on('GET', '/cv-versions', () => {
      if (phase === 'initial') return { body: [row, other] }
      if (phase === 'failing') {
        return { status: 503, body: { type: 'about:blank', title: 'Unavailable', status: 503, code: 'CV_STORAGE_UNAVAILABLE' } }
      }
      return { body: [{ id: 'cv-1', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' }, other] }
    })
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'token-1' } }))
    api.on('DELETE', '/cv-versions/cv-1', () => ({ status: 202, body: { id: 'cv-1', lifecycle: 'deletion_pending' } }))
    renderAt(<CVsPage />, { path: '/cvs' })

    const active = (await screen.findByText('Backend 2026')).closest('article') as HTMLElement
    fireEvent.click(within(active).getByRole('button', { name: 'Delete permanently…' }))
    fireEvent.change(await screen.findByLabelText('Type the CV name to confirm'), { target: { value: 'Backend 2026' } })
    phase = 'failing'
    fireEvent.click(screen.getByRole('button', { name: 'Delete permanently' }))

    const pending = (await screen.findByText('Deleting…')).closest('article') as HTMLElement
    expect(pending).toHaveAttribute('aria-disabled', 'true')
    expect(within(pending).queryByText('Backend 2026')).not.toBeInTheDocument()
    expect(within(pending).getByRole('button', { name: 'Unavailable' })).toBeDisabled()
    expect(within(pending).queryByRole('button', { name: 'Suggest evidence with Claude' })).not.toBeInTheDocument()
    expect(screen.getByText('Second CV')).toBeInTheDocument()
    expect(api.requests.some((r) => r.method === 'DELETE' && r.path === '/cv-versions/cv-1')).toBe(true)

    phase = 'deleted'
    await waitFor(() => expect(screen.getByText('Deleted CV')).toBeInTheDocument(), { timeout: 5000 })
    expect(screen.queryByText('Deleting…')).not.toBeInTheDocument()
    expect(screen.getByText('Second CV')).toBeInTheDocument()
  })

  it('retries a failed delete with the same action id and token', async () => {
    const api = installMockApi()
    mount(api)
    let attempts = 0
    api.on('DELETE', '/cv-versions/cv-1', () => {
      attempts += 1
      return attempts === 1
        ? { status: 503, body: { code: 'CV_STORAGE_UNAVAILABLE', title: 'Unavailable', status: 503 } }
        : { status: 202, body: { id: 'cv-1', lifecycle: 'deletion_pending' } }
    })

    fireEvent.click(await screen.findByRole('button', { name: 'Delete permanently…' }))
    fireEvent.change(await screen.findByLabelText('Type the CV name to confirm'), {
      target: { value: 'Backend 2026' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Delete permanently' }))
    await waitFor(() => expect(attempts).toBe(1))

    fireEvent.click(await screen.findByRole('button', { name: 'Delete permanently' }))
    await waitFor(() => expect(attempts).toBe(2))

    const deletes = api.requests.filter((r) => r.method === 'DELETE')
    expect(deletes[0].headers.get('x-action-id')).toBe(deletes[1].headers.get('x-action-id'))
    expect(deletes[0].headers.get('x-confirmation-token')).toBe(deletes[1].headers.get('x-confirmation-token'))
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')).toHaveLength(1)
  })
})
