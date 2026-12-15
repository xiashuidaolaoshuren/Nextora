import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { CVsPage } from './CVsPage'

const base = {
  fileName: 'resume.pdf',
  contentType: 'application/pdf',
  parentVersionId: null,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

describe('CVsPage', () => {
  it('shows the empty state when no CV is uploaded', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [] }))

    renderAt(<CVsPage />, { path: '/cvs' })

    expect(await screen.findByText('No CVs yet')).toBeInTheDocument()
  })

  it('distinguishes active, default, archived, low-text, deleting and deleted CVs', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({
      body: [
        {
          ...base,
          id: 'cv-active',
          lifecycle: 'active',
          label: 'Backend 2026',
          extractionState: 'ready',
          isDefault: true,
        },
        {
          ...base,
          id: 'cv-archived',
          lifecycle: 'archived',
          label: 'Old',
          extractionState: 'ready',
          isDefault: false,
        },
        {
          ...base,
          id: 'cv-scan',
          lifecycle: 'active',
          label: 'Scanned',
          extractionState: 'no_text',
          isDefault: false,
        },
        { id: 'cv-pending', lifecycle: 'deletion_pending' },
        { id: 'cv-deleted', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' },
      ],
    }))

    renderAt(<CVsPage />, { path: '/cvs' })

    const active = (await screen.findByText('Backend 2026')).closest('article') as HTMLElement
    expect(within(active).getByText('Default')).toBeInTheDocument()

    const archived = screen.getByText('Old').closest('article') as HTMLElement
    expect(within(archived).getByText('Archived')).toBeInTheDocument()

    const scan = screen.getByText('Scanned').closest('article') as HTMLElement
    expect(within(scan).getByText(/may be a scanned pdf/i)).toBeInTheDocument()
    expect(within(scan).getByRole('link', { name: /add evidence manually/i })).toHaveAttribute(
      'href',
      '/evidence',
    )

    const pending = screen.getByText('Deleting…').closest('article') as HTMLElement
    expect(pending).toHaveAttribute('aria-disabled', 'true')
    expect(within(pending).queryByRole('button')).toBeDisabled()

    const deleted = screen.getByText('Deleted CV').closest('article') as HTMLElement
    expect(within(deleted).getByText(/confirmed from it was kept/i)).toBeInTheDocument()
  })

  it('points a failed extraction to manual Evidence without offering suggestions', async () => {
    const api = installMockApi()
    api.on('GET', '/workspace', () => ({
      body: {
        storage: 'local',
        model: { available: true, provider: 'Anthropic', model: 'example-model' },
        disclosureVersion: 1,
      },
    }))
    api.on('GET', '/cv-versions', () => ({
      body: [
        {
          ...base,
          id: 'cv-failed',
          lifecycle: 'active',
          label: 'Damaged',
          extractionState: 'failed',
          isDefault: false,
        },
      ],
    }))

    renderAt(<CVsPage />, { path: '/cvs' })

    const failed = (await screen.findByText('Damaged')).closest('article') as HTMLElement
    expect(within(failed).getByText(/text could not be extracted/i)).toBeInTheDocument()
    expect(within(failed).queryByText(/scanned pdf/i)).not.toBeInTheDocument()
    expect(within(failed).getByRole('link', { name: /add evidence manually/i })).toHaveAttribute('href', '/evidence')
    expect(within(failed).queryByRole('button', { name: /suggest evidence/i })).not.toBeInTheDocument()
    expect(within(failed).getByRole('button', { name: 'Open original' })).toBeInTheDocument()
  })
})
