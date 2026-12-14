import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { EvidencePage } from './EvidencePage'

const cv = {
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

const suggested = {
  id: '00000000-0000-0000-0000-000000000001',
  kind: 'experience',
  title: 'Data intern at Lantau Retail',
  description: 'Built weekly sales dashboards.',
  organization: null,
  startDate: null,
  endDate: null,
  source: 'cv_import',
  cvVersionId: 'cv-1',
  status: 'suggested',
}

function mountWith(items: unknown[]) {
  const api = installMockApi()
  api.on('GET', '/evidence', () => ({ body: items }))
  api.on('GET', '/cv-versions', () => ({ body: [cv] }))
  renderAt(<EvidencePage />, { path: '/evidence', routePattern: '/evidence/*' })
  return api
}

describe('Evidence library', () => {
  it('shows a suggestion under its kind with the CV it came from', async () => {
    mountWith([suggested])

    expect(await screen.findByRole('heading', { name: 'Data intern at Lantau Retail' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Experience' })).toBeInTheDocument()
    expect(screen.getByText('Suggestion')).toBeInTheDocument()
    expect(screen.getByText('From CV: Backend 2026')).toBeInTheDocument()
  })

  it('filters by review status with counts, defaulting to To review', async () => {
    const confirmed = {
      ...suggested,
      id: '00000000-0000-0000-0000-000000000002',
      kind: 'skill',
      title: 'Confirmed skill',
      source: 'manual',
      cvVersionId: null,
      status: 'confirmed',
    }
    mountWith([suggested, confirmed])

    expect(await screen.findByRole('button', { name: 'To review (1)' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Confirmed (1)' })).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByRole('button', { name: 'Rejected (0)' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Confirmed skill' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Confirmed (1)' }))

    expect(await screen.findByRole('heading', { name: 'Confirmed skill' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Data intern at Lantau Retail' })).not.toBeInTheDocument()
  })

  it('says everything is caught up when To review is empty', async () => {
    mountWith([{ ...suggested, status: 'confirmed' }])

    expect(await screen.findByText('Nothing to review')).toBeInTheDocument()
  })

  it('starts an empty library with ways to add evidence instead of tabs', async () => {
    mountWith([])

    expect(await screen.findByText('No evidence yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Go to CVs' })).toHaveAttribute('href', '/cvs')
    expect(screen.queryByRole('group', { name: 'Filter evidence' })).not.toBeInTheDocument()
  })
})

describe('reviewing a suggestion', () => {
  it('confirms and rejects a suggestion with the matching review decision', async () => {
    const api = mountWith([suggested])
    api.on('POST', '/evidence/00000000-0000-0000-0000-000000000001/review', () => ({ status: 204 }))

    fireEvent.click(await screen.findByRole('button', { name: 'Confirm' }))
    await waitFor(() => {
      expect(api.requests.some((r) => r.method === 'POST' && r.path.endsWith('/review'))).toBe(true)
    })
    expect(api.requests.find((r) => r.path.endsWith('/review'))?.body).toEqual({ decision: 'confirm' })

    fireEvent.click(screen.getByRole('button', { name: 'Reject' }))
    await waitFor(() => {
      expect(api.requests.filter((r) => r.path.endsWith('/review')).map((r) => r.body)).toEqual([
        { decision: 'confirm' },
        { decision: 'reject' },
      ])
    })
  })
})

describe('Evidence detail', () => {
  const itemId = '00000000-0000-0000-0000-00000000000a'
  const missingId = '00000000-0000-0000-0000-0000000000ff'

  it('opens one owned item by ID and shows only that item', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [] }))
    api.on('GET', `/evidence/${itemId}`, () => ({ body: { ...suggested, id: itemId, title: 'Card A' } }))
    renderAt(<EvidencePage />, { path: `/evidence/${itemId}`, routePattern: '/evidence/*' })

    expect(await screen.findByRole('heading', { name: 'Card A' })).toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Filter evidence' })).not.toBeInTheDocument()
  })

  it('shows not-found for a missing or foreign ID', async () => {
    const api = installMockApi()
    api.on('GET', '/cv-versions', () => ({ body: [] }))
    api.on('GET', `/evidence/${missingId}`, () => ({
      status: 404,
      body: { type: 'about:blank', title: 'Not found', status: 404, code: 'NOT_FOUND' },
    }))
    renderAt(<EvidencePage />, { path: `/evidence/${missingId}`, routePattern: '/evidence/*' })

    expect(await screen.findByText('That record could not be found.')).toBeInTheDocument()
  })
})

describe('rejected evidence', () => {
  it('says a rejected item is not used and offers no action on it', async () => {
    const rejected = { ...suggested, id: '00000000-0000-0000-0000-00000000000d', title: 'Rejected item', status: 'rejected' }
    mountWith([rejected])

    fireEvent.click(await screen.findByRole('button', { name: 'Rejected (1)' }))

    const card = (await screen.findByRole('heading', { name: 'Rejected item' })).closest('article') as HTMLElement
    expect(within(card).getByText('Not used')).toBeInTheDocument()
    expect(within(card).queryByRole('button')).not.toBeInTheDocument()
  })
})

describe('keeping place in a batch of suggestions', () => {
  it('moves focus to the next suggestion after one is confirmed and leaves the others in place', async () => {
    const batch = (id: string, title: string) => ({ ...suggested, id, title })
    const first = batch('00000000-0000-0000-0000-00000000000a', 'Card A')
    const second = batch('00000000-0000-0000-0000-00000000000b', 'Card B')
    const third = batch('00000000-0000-0000-0000-00000000000c', 'Card C')
    const api = mountWith([first, second, third])
    api.on('POST', '/evidence/00000000-0000-0000-0000-00000000000b/review', () => ({ status: 204 }))

    const cardB = (await screen.findByRole('heading', { name: 'Card B' })).closest('article') as HTMLElement
    fireEvent.click(within(cardB).getByRole('button', { name: 'Confirm' }))

    api.on('GET', '/evidence', () => ({ body: [first, third] }))
    await waitFor(() => {
      expect(screen.queryByRole('heading', { name: 'Card B' })).not.toBeInTheDocument()
    })
    expect(screen.getByRole('heading', { name: 'Card A' })).toBeInTheDocument()
    expect(document.activeElement).toBe(document.getElementById(`ev-${third.id}`))
  })
})

describe('keeping place across kind groups', () => {
  it('focuses the card that follows on screen, not the next one in API order', async () => {
    const experienceA = { ...suggested, id: '00000000-0000-0000-0000-0000000000e1', title: 'Experience A' }
    const projectB = { ...suggested, id: '00000000-0000-0000-0000-0000000000e2', kind: 'project', title: 'Project B' }
    const experienceC = { ...suggested, id: '00000000-0000-0000-0000-0000000000e3', title: 'Experience C' }
    const api = mountWith([experienceA, projectB, experienceC])
    api.on('POST', `/evidence/${experienceA.id}/review`, () => ({ status: 204 }))

    // On screen: Experience A, Experience C, then Project B.
    const cardA = (await screen.findByRole('heading', { name: 'Experience A' })).closest('article') as HTMLElement
    fireEvent.click(within(cardA).getByRole('button', { name: 'Confirm' }))

    api.on('GET', '/evidence', () => ({ body: [projectB, experienceC] }))
    await waitFor(() => {
      expect(screen.queryByRole('heading', { name: 'Experience A' })).not.toBeInTheDocument()
    })
    expect(document.activeElement).toBe(document.getElementById(`ev-${experienceC.id}`))
  })
})

describe('editing a suggestion before confirming', () => {
  it('edit and confirm sends only the fields that changed', async () => {
    const api = mountWith([suggested])
    api.on('POST', '/evidence/00000000-0000-0000-0000-000000000001/review', () => ({ status: 204 }))

    fireEvent.click(await screen.findByRole('button', { name: 'Edit and confirm' }))
    fireEvent.change(screen.getByLabelText('Title'), { target: { value: 'Data intern, Lantau Retail' } })
    fireEvent.click(screen.getByRole('button', { name: 'Confirm edited version' }))

    await waitFor(() => {
      expect(api.requests.find((r) => r.path.endsWith('/review'))?.body).toEqual({
        decision: 'confirm',
        edits: { title: 'Data intern, Lantau Retail' },
      })
    })
  })
})

describe('confirmed evidence', () => {
  it('edits a confirmed item with PATCH and withdraws it with one review decision', async () => {
    const confirmed = {
      id: '00000000-0000-0000-0000-000000000002',
      kind: 'experience',
      title: 'Warehouse lead',
      description: 'Led a team of four.',
      organization: null,
      startDate: null,
      endDate: null,
      source: 'manual',
      cvVersionId: null,
      status: 'confirmed',
    }
    const api = mountWith([confirmed])
    api.on('PATCH', '/evidence/00000000-0000-0000-0000-000000000002', () => ({
      body: { ...confirmed, title: 'Warehouse supervisor' },
    }))
    api.on('POST', '/evidence/00000000-0000-0000-0000-000000000002/review', () => ({ status: 204 }))

    fireEvent.click(await screen.findByRole('button', { name: 'Confirmed (1)' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    fireEvent.change(screen.getByLabelText('Title'), { target: { value: 'Warehouse supervisor' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }))

    await waitFor(() => {
      expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ title: 'Warehouse supervisor' })
    })
    // Withdrawing is final, so it asks first. Cancel sends nothing.
    fireEvent.click(await screen.findByRole('button', { name: 'Withdraw' }))
    const ask = await screen.findByRole('dialog', { name: 'Withdraw this evidence?' })
    expect(ask).toHaveTextContent('It will no longer be used in matching, and it cannot be restored.')
    fireEvent.click(within(ask).getByRole('button', { name: 'Cancel' }))
    expect(api.requests.some((r) => r.path.endsWith('/review'))).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Withdraw' }))
    const again = await screen.findByRole('dialog', { name: 'Withdraw this evidence?' })
    fireEvent.click(within(again).getByRole('button', { name: 'Withdraw' }))
    await waitFor(() => {
      expect(api.requests.find((r) => r.path.endsWith('/review'))?.body).toEqual({ decision: 'withdraw' })
    })
  })
})

describe('manual Evidence entry', () => {
  it('adds a confirmed item with no confirmation or model request', async () => {
    const api = mountWith([])
    const created = {
      id: '00000000-0000-0000-0000-000000000003',
      kind: 'experience',
      title: 'Warehouse lead',
      description: 'Led a team of four.',
      organization: null,
      startDate: null,
      endDate: null,
      source: 'manual',
      cvVersionId: null,
      status: 'confirmed',
    }
    api.on('POST', '/evidence', () => ({ status: 201, body: created }))
    api.on('GET', '/evidence', () => ({ body: [created] }))

    // An empty library offers Add evidence twice: in the page head and in its empty state.
    fireEvent.click((await screen.findAllByRole('button', { name: 'Add evidence' }))[0])
    fireEvent.change(screen.getByLabelText('Title'), { target: { value: 'Warehouse lead' } })
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Led a team of four.' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save evidence' }))

    expect(await screen.findByRole('button', { name: 'Confirmed (1)' })).toBeInTheDocument()
    expect(api.requests.find((r) => r.method === 'POST' && r.path === '/evidence')?.body).toEqual({
      kind: 'experience',
      title: 'Warehouse lead',
      description: 'Led a team of four.',
    })
    expect(api.requests.some((r) => r.path.startsWith('/confirmations'))).toBe(false)
  })
})
