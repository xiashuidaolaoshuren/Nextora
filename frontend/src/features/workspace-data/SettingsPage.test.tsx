import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { installMockApi, type MockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { SettingsPage } from './SettingsPage'

let api: MockApi

beforeEach(() => {
  api = installMockApi()
  api.on('GET', '/workspace', () => ({ body: { storage: 'local', model: { available: false }, disclosureVersion: 1 } }))
  api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '0' } }))
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:zip'), revokeObjectURL: vi.fn() }))
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('portable export', () => {
  it('downloads one ZIP named for v1 and states that it is not a restore', async () => {
    api.on('GET', '/workspace/export', () => new Response(new Uint8Array([0x50, 0x4b]), {
      status: 200,
      headers: { 'Content-Type': 'application/zip' },
    }))
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    expect(screen.getByText(/cannot be imported or used to restore/i)).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Download ZIP' }))

    await waitFor(() => expect(click).toHaveBeenCalledTimes(1))
    expect(api.requests.some((r) => r.method === 'GET' && r.path === '/workspace/export')).toBe(true)
    const link = click.mock.contexts[0] as HTMLAnchorElement
    expect(link.download).toBe('nextora-workspace-v1.zip')
  })
})

describe('delete-all confirmation', () => {
  it('approves the current generation once, then posts the same action and token', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    api.on('POST', '/workspace/delete-all', () => ({ status: 202, body: { state: 'pending', generation: '5' } }))

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    fireEvent.click(screen.getByRole('button', { name: 'Delete all local data…' }))
    const dialog = screen.getByRole('dialog', { name: 'Delete all local data?' })
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))

    await waitFor(() =>
      expect(api.requests.some((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toBe(true),
    )
    const approval = api.requests.find((r) => r.method === 'POST' && r.path === '/confirmations')
    expect(approval?.headers.get('X-CSRF-Token')).toBe('csrf-1')
    const body = approval?.body as { purpose: string; actionId: string; intent: unknown; resourceId?: string }
    expect(body.purpose).toBe('workspace_delete_all')
    expect(body.resourceId).toBeUndefined()
    expect(body.intent).toEqual({ generation: '4' })

    const post = api.requests.find((r) => r.method === 'POST' && r.path === '/workspace/delete-all')
    expect(post?.body).toEqual({ actionId: body.actionId, confirmationToken: 'tok-1' })
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toHaveLength(1)
  })
})

describe('delete-all refusal', () => {
  it('shows the refusal, refetches status, never resubmits by itself, and a new click uses a new action', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok' } }))
    let posts = 0
    api.on('POST', '/workspace/delete-all', () => {
      posts += 1
      return posts === 1
        ? { status: 409, body: { code: 'WORKSPACE_CHANGED', status: 409 } }
        : { status: 202, body: { state: 'pending', generation: '5' } }
    })

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    fireEvent.click(screen.getByRole('button', { name: 'Delete all local data…' }))
    const dialog = screen.getByRole('dialog', { name: 'Delete all local data?' })
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))

    expect(await within(dialog).findByRole('alert')).toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(posts).toBe(1)
    expect(api.requests.filter((r) => r.method === 'GET' && r.path === '/workspace/delete-all').length).toBeGreaterThanOrEqual(2)

    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))
    await waitFor(() => expect(posts).toBe(2))
    const actionIds = api.requests
      .filter((r) => r.method === 'POST' && r.path === '/confirmations')
      .map((r) => (r.body as { actionId: string }).actionId)
    expect(actionIds).toHaveLength(2)
    expect(actionIds[0]).not.toBe(actionIds[1])
  })
})

describe('delete-all approval dialog', () => {
  it('explains the scope and limits, keeps confirm disabled until DELETE is typed, and cancel sends nothing', async () => {
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })

    fireEvent.click(screen.getByRole('button', { name: 'Delete all local data…' }))
    const dialog = screen.getByRole('dialog', { name: 'Delete all local data?' })
    expect(within(dialog).getByText(/cannot be undone/i)).toBeInTheDocument()
    expect(within(dialog).getByText(/already downloaded/i)).toBeInTheDocument()
    expect(within(dialog).getByText(/already sent to an AI provider/i)).toBeInTheDocument()

    const confirm = within(dialog).getByRole('button', { name: 'Delete everything' })
    expect(confirm).toBeDisabled()
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    expect(confirm).toBeEnabled()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(api.requests.some((r) => r.method === 'POST')).toBe(false)
  })

  it('closes on Escape without sending anything', async () => {
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    fireEvent.click(screen.getByRole('button', { name: 'Delete all local data…' }))
    const dialog = screen.getByRole('dialog', { name: 'Delete all local data?' })
    fireEvent(dialog, new Event('cancel', { cancelable: true }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(api.requests.some((r) => r.method === 'POST')).toBe(false)
  })
})

describe('keyboard focus', () => {
  it.each(['Escape', 'Cancel'])('returns to the delete button after %s', (how) => {
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const trigger = screen.getByRole('button', { name: 'Delete all local data…' })
    trigger.focus()
    fireEvent.click(trigger)
    const dialog = screen.getByRole('dialog')
    within(dialog).getByRole('button', { name: 'Cancel' }).focus()
    if (how === 'Escape') {
      fireEvent(dialog, new Event('cancel', { cancelable: true }))
    } else {
      fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    }
    expect(trigger).toHaveFocus()
  })

  it('stays on the export button while in flight, without sending a second request', async () => {
    api.on('GET', '/workspace/export', () => new Promise<Response>(() => {}))
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const button = screen.getByRole('button', { name: 'Download ZIP' })
    fireEvent.click(button)
    await waitFor(() => expect(button).toHaveAttribute('aria-disabled', 'true'))
    // A natively disabled button drops keyboard focus in real browsers.
    expect(button).not.toHaveAttribute('disabled')
    fireEvent.click(button)
    await new Promise((resolve) => setTimeout(resolve, 20))
    expect(api.requests.filter((r) => r.path === '/workspace/export')).toHaveLength(1)
  })
})

describe('export failures', () => {
  it.each([
    ['busy', { status: 503, body: { code: 'EXPORT_BUSY', status: 503 } }],
    ['unavailable', { status: 503, body: { code: 'EXPORT_UNAVAILABLE', status: 503 } }],
    ['unknown', { status: 500, body: { status: 500 } }],
  ])('shows an alert and saves no file when the export is %s', async (_name, response) => {
    api.on('GET', '/workspace/export', () => response)
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    fireEvent.click(screen.getByRole('button', { name: 'Download ZIP' }))

    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(click).not.toHaveBeenCalled()
    expect(URL.createObjectURL).not.toHaveBeenCalled()
  })
})
