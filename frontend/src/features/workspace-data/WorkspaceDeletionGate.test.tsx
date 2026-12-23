import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { useEffect, type ReactElement } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from '../../app/App'
import { api as clientApi } from '../../api/client'
import { installMockApi, type MockApi } from '../../test/mockApi'
import { renderAt as renderInProviders } from '../../test/renderApp'
import { WorkspaceDeletionGate } from './WorkspaceDeletionGate'

let api: MockApi

beforeEach(() => {
  window.localStorage.clear()
  api = installMockApi()
  api.on('GET', '/workspace', () => ({ body: { storage: 'local', model: { available: false }, disclosureVersion: 1 } }))
})

afterEach(() => {
  window.history.pushState({}, '', '/')
})

function renderApp(path: string) {
  window.history.pushState({}, '', path)
  return render(<App />)
}

const renderAt = (ui: ReactElement, options: { path: string; routePattern: string }) =>
  renderInProviders(ui, options)

function OwnedContent() {
  useEffect(() => {
    void clientApi.GET('/jobs')
  }, [])
  return <p>workspace</p>
}

describe('initial status gate', () => {
  it('withholds the candidate shell and owned requests until the first status is ready', async () => {
    let release = () => {}
    const held = new Promise<void>((resolve) => { release = resolve })
    api.on('GET', '/workspace/delete-all', async () => {
      await held
      return { body: { state: 'ready', generation: '4' } }
    })
    api.on('GET', '/workspace', () => ({ body: { storage: 'local', model: { available: false }, disclosureVersion: 1 } }))
    api.on('GET', '/jobs', () => ({ body: [] }))
    renderApp('/jobs')

    expect(await screen.findByText('Checking your workspace…')).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(api.requests.some((r) => r.path === '/workspace' || r.path === '/jobs')).toBe(false)

    release()
    expect(await screen.findByRole('heading', { level: 1, name: 'Jobs' })).toBeInTheDocument()
    expect(api.requests.some((r) => r.path === '/jobs')).toBe(true)
  })

  it('recovers through retry from a failed first status request without mounting owned content', async () => {
    let calls = 0
    api.on('GET', '/workspace/delete-all', () => {
      calls += 1
      return calls === 1
        ? { status: 500, body: { status: 500 } }
        : { body: { state: 'ready', generation: '4' } }
    })
    api.on('GET', '/jobs', () => ({ body: [] }))
    renderAt(<WorkspaceDeletionGate><OwnedContent /></WorkspaceDeletionGate>, {
      path: '/jobs',
      routePattern: '/*',
    })

    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot reach your workspace.')
    expect(screen.queryByText('workspace')).not.toBeInTheDocument()
    expect(api.requests.some((r) => r.path === '/jobs')).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('workspace')).toBeInTheDocument()
    await waitFor(() => expect(api.requests.some((r) => r.path === '/jobs')).toBe(true))
  })
})

describe('reset after deletion', () => {
  it('resets the browser once after a pending deletion finishes', async () => {
    let calls = 0
    api.on('GET', '/workspace/delete-all', () => {
      calls += 1
      return calls === 1
        ? { body: { state: 'pending', generation: '5' } }
        : { body: { state: 'ready', generation: '6' } }
    })
    const onReset = vi.fn()
    renderAt(<WorkspaceDeletionGate onReset={onReset}><p>workspace</p></WorkspaceDeletionGate>, {
      path: '/jobs',
      routePattern: '/*',
    })

    await waitFor(() => expect(onReset).toHaveBeenCalledTimes(1), { timeout: 6000 })
    expect(screen.queryByText('workspace')).not.toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 2500))
    expect(onReset).toHaveBeenCalledTimes(1)
  }, 15000)

  it('keeps the workspace hidden when a pending deletion finishes at the same generation', async () => {
    let calls = 0
    api.on('GET', '/workspace/delete-all', () => {
      calls += 1
      return calls === 1
        ? { body: { state: 'pending', generation: '5' } }
        : { body: { state: 'ready', generation: '5' } }
    })
    const onReset = vi.fn()
    renderAt(<WorkspaceDeletionGate onReset={onReset}><p>workspace</p></WorkspaceDeletionGate>, {
      path: '/jobs',
      routePattern: '/*',
    })

    expect(await screen.findByRole('heading', { level: 1, name: 'Deleting this workspace' })).toBeInTheDocument()
    await waitFor(() => expect(onReset).toHaveBeenCalledTimes(1), { timeout: 6000 })
    expect(screen.queryByText('workspace')).not.toBeInTheDocument()
  }, 15000)

  it('never resets while the workspace stays ready', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    const onReset = vi.fn()
    renderAt(<WorkspaceDeletionGate onReset={onReset}><p>workspace</p></WorkspaceDeletionGate>, {
      path: '/jobs',
      routePattern: '/*',
    })
    expect(await screen.findByText('workspace')).toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 2500))
    expect(onReset).not.toHaveBeenCalled()
  }, 15000)
})

describe('acceptance shows pending at once', () => {
  it('switches to the status screen from the 202 response, before any status poll', async () => {
    // The status endpoint still reports ready, as if its next answer had not arrived yet.
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok' } }))
    api.on('POST', '/workspace/delete-all', () => ({ status: 202, body: { state: 'pending', generation: '5' } }))

    renderApp('/settings')
    const trigger = await screen.findByRole('button', { name: 'Delete all local data…' })
    await waitFor(() => expect(trigger).not.toHaveAttribute('aria-disabled', 'true'))
    fireEvent.click(trigger)
    const dialog = screen.getByRole('dialog', { name: 'Delete all local data?' })
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))

    expect(await screen.findByRole('heading', { level: 1, name: 'Deleting this workspace' }, { timeout: 1000 })).toBeInTheDocument()
  })
})

describe('pending deletion gate', () => {
  it('replaces the whole shell with the status screen while deletion is pending', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'pending', generation: '5' } }))
    renderApp("/jobs")

    expect(await screen.findByRole('heading', { level: 1, name: 'Deleting this workspace' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Jobs' })).not.toBeInTheDocument()
  })

  it('keeps the status screen when a later status poll fails', async () => {
    let calls = 0
    api.on('GET', '/workspace/delete-all', () => {
      calls += 1
      return calls === 1
        ? { body: { state: 'pending', generation: '5' } }
        : { status: 500, body: { status: 500 } }
    })
    renderApp("/jobs")

    expect(await screen.findByRole('heading', { level: 1, name: 'Deleting this workspace' })).toBeInTheDocument()
    await waitFor(() => expect(calls).toBeGreaterThanOrEqual(2), { timeout: 4000 })
    expect(screen.getByRole('heading', { level: 1, name: 'Deleting this workspace' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })
})
