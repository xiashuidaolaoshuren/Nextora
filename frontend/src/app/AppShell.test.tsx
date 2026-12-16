import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import en from '../i18n/catalogs/en.json'
import { renderWithIntl } from '../test/renderWithIntl'
import { AppShell } from './AppShell'

function renderShell() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  })
  return renderWithIntl(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <AppShell />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function workspaceResponse(overrides: Record<string, unknown> = {}) {
  return new Response(
    JSON.stringify({
      storage: 'local',
      model: { available: false },
      disclosureVersion: 1,
      ...overrides,
    }),
    { status: 200, headers: { 'Content-Type': 'application/json' } },
  )
}

afterEach(() => {
  vi.unstubAllGlobals()
})

function ScrollProbe() {
  const navigate = useNavigate()
  return (
    <>
      <button type="button" onClick={() => navigate('/jobs/1')}>go job</button>
      <button type="button" onClick={() => navigate('/applications/x')}>go application</button>
      <button type="button" onClick={() => navigate('/applications')}>go list</button>
    </>
  )
}

describe('AppShell page changes', () => {
  it('starts a different page at the top, but keeps the position when only the sheet opens or closes', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => workspaceResponse()))
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } })
    renderWithIntl(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/jobs']}>
          <Routes>
            <Route element={<AppShell />}>
              <Route path="*" element={<ScrollProbe />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    scrollTo.mockClear()

    fireEvent.click(screen.getByRole('button', { name: 'go job' }))
    expect(scrollTo).toHaveBeenCalledWith(0, 0)
    scrollTo.mockClear()

    fireEvent.click(screen.getByRole('button', { name: 'go application' }))
    expect(scrollTo).toHaveBeenCalledWith(0, 0)
    scrollTo.mockClear()

    fireEvent.click(screen.getByRole('button', { name: 'go list' }))
    expect(scrollTo).not.toHaveBeenCalled()
    scrollTo.mockRestore()
  })
})

describe('AppShell status', () => {
  it('shows a neutral loading state without claiming a model', () => {
    vi.stubGlobal('fetch', vi.fn(() => new Promise(() => {})))
    renderShell()
    expect(screen.getByText(en['shell.status.loading'])).toBeInTheDocument()
    expect(screen.queryByText(/No model/)).toBeNull()
    expect(screen.queryByText(/ready/)).toBeNull()
  })

  it('reports local storage and no model', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(workspaceResponse()))
    renderShell()
    expect(await screen.findByText(en['shell.status.localNoModel'])).toBeInTheDocument()
  })

  it.each(['Anthropic', 'DeepSeek'])('names %s when the workspace reports it as ready', async (provider) => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(workspaceResponse({ model: { available: true, provider } })),
    )
    renderShell()
    expect(await screen.findByText(`Stored on this computer · ${provider} ready`)).toBeInTheDocument()
  })

  it('does not invent a provider when the model is ready without one', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(workspaceResponse({ model: { available: true } })),
    )
    renderShell()
    expect(
      await screen.findByText(en['shell.status.localModelReadyGeneric']),
    ).toBeInTheDocument()
  })

  it('does not claim local storage for an unrecognized storage value', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(workspaceResponse({ storage: 'elsewhere' })),
    )
    renderShell()
    expect(await screen.findByText(en['shell.status.storageUnknown'])).toBeInTheDocument()
    expect(screen.queryByText(/Stored on this computer/)).toBeNull()
  })

  it('reports an unreachable workspace and recovers on retry', async () => {
    const fetch = vi
      .fn()
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValueOnce(workspaceResponse())
    vi.stubGlobal('fetch', fetch)
    renderShell()
    expect(await screen.findByText(en['shell.status.unreachable'])).toBeInTheDocument()
    expect(screen.queryByText(/No model/)).toBeNull()

    fireEvent.click(screen.getByRole('button', { name: en['shell.status.retry'] }))
    await waitFor(() =>
      expect(screen.getByText(en['shell.status.localNoModel'])).toBeInTheDocument(),
    )
    expect(fetch).toHaveBeenCalledTimes(2)
  })
})
