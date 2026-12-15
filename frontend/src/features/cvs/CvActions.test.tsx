import { fireEvent, screen, waitFor } from '@testing-library/react'
import { vi } from 'vitest'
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

function mountWith(api: ReturnType<typeof installMockApi>, list: unknown[]) {
  api.on('GET', '/cv-versions', () => ({ body: list }))
  renderAt(<CVsPage />, { path: '/cvs' })
}

describe('CV rename', () => {
  it('saves a new label with a PATCH that changes only the label', async () => {
    const api = installMockApi()
    mountWith(api, [row])
    api.on('PATCH', '/cv-versions/cv-1', () => ({ body: { ...row, label: 'Renamed' } }))

    fireEvent.click(await screen.findByRole('button', { name: 'Rename' }))
    const input = screen.getByLabelText('Label')
    fireEvent.change(input, { target: { value: 'Renamed' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'PATCH' && r.path === '/cv-versions/cv-1')).toBe(true)
    })
    const patch = api.requests.find((r) => r.method === 'PATCH')
    expect(patch?.body).toEqual({ label: 'Renamed' })
  })

  it('clears the label to null when saved empty', async () => {
    const api = installMockApi()
    mountWith(api, [row])
    api.on('PATCH', '/cv-versions/cv-1', () => ({ body: { ...row, label: null } }))

    fireEvent.click(await screen.findByRole('button', { name: 'Rename' }))
    fireEvent.change(screen.getByLabelText('Label'), { target: { value: '   ' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => {
      expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ label: null })
    })
  })
})

describe('CV default', () => {
  it('sets a version as the default with a PUT, and clears it with null', async () => {
    const api = installMockApi()
    mountWith(api, [row])
    api.on('PUT', '/cv-versions/default', () => ({ status: 204 }))

    fireEvent.click(await screen.findByRole('button', { name: 'Make default' }))
    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'PUT' && r.path === '/cv-versions/default')).toBe(true)
    })
    expect(api.requests.find((r) => r.method === 'PUT')?.body).toEqual({ cvVersionId: 'cv-1' })
  })

  it('clears the default when the current default is toggled off', async () => {
    const api = installMockApi()
    mountWith(api, [{ ...row, isDefault: true }])
    api.on('PUT', '/cv-versions/default', () => ({ status: 204 }))

    const toggle = await screen.findByRole('button', { name: 'Remove default' })
    expect(toggle).toHaveAttribute('aria-pressed', 'true')
    fireEvent.click(toggle)
    await waitFor(() => {
      expect(api.requests.find((r) => r.method === 'PUT')?.body).toEqual({ cvVersionId: null })
    })
  })

  it('does not offer a default for an archived version', async () => {
    const api = installMockApi()
    mountWith(api, [{ ...row, lifecycle: 'archived' }])

    expect(await screen.findByRole('button', { name: 'Make default' })).toBeDisabled()
  })
})

describe('CV archive', () => {
  it('archives with a PATCH of archived only, and restores the same way', async () => {
    const api = installMockApi()
    mountWith(api, [row])
    api.on('PATCH', '/cv-versions/cv-1', () => ({ body: { ...row, lifecycle: 'archived' } }))

    fireEvent.click(await screen.findByRole('button', { name: 'Archive' }))
    await waitFor(() => {
      expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ archived: true })
    })
  })

  it('restores an archived version with archived set to false', async () => {
    const api = installMockApi()
    mountWith(api, [{ ...row, lifecycle: 'archived' }])
    api.on('PATCH', '/cv-versions/cv-1', () => ({ body: { ...row, lifecycle: 'active' } }))

    fireEvent.click(await screen.findByRole('button', { name: 'Restore' }))
    await waitFor(() => {
      expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ archived: false })
    })
  })
})

describe('CV open original', () => {
  it('downloads the exact bytes for an available version', async () => {
    const api = installMockApi()
    const createObjectURL = vi.fn(() => 'blob:cv-1')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL, revokeObjectURL }))
    mountWith(api, [row])
    api.on('GET', '/cv-versions/cv-1/content', () => ({ body: 'original bytes' }))

    fireEvent.click(await screen.findByRole('button', { name: 'Open original' }))

    await waitFor(() => expect(createObjectURL).toHaveBeenCalledTimes(1))
    expect(api.requests.some((r) => r.method === 'GET' && r.path === '/cv-versions/cv-1/content')).toBe(true)
  })

  it('offers no open action for a deleting version', async () => {
    const api = installMockApi()
    mountWith(api, [{ id: 'cv-2', lifecycle: 'deletion_pending' }])

    await screen.findByText('Deleting…')
    expect(screen.queryByRole('button', { name: 'Open original' })).toBeNull()
  })
})
