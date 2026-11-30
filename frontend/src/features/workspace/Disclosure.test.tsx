import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, screen } from '@testing-library/react'
import { useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import en from '../../i18n/catalogs/en.json'
import { renderWithIntl } from '../../test/renderWithIntl'
import { Disclosure, DISCLOSURE_KEY } from './Disclosure'

function stubWorkspace(disclosureVersion = 1) {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          storage: 'local',
          model: { available: false },
          disclosureVersion,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    ),
  )
}

function Sibling() {
  const [clicks, setClicks] = useState(0)
  return (
    <button type="button" onClick={() => setClicks(clicks + 1)}>
      {`clicks:${clicks}`}
    </button>
  )
}

function renderDisclosure() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  })
  return renderWithIntl(
    <QueryClientProvider client={client}>
      <Disclosure />
      <Sibling />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  window.localStorage.clear()
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('Disclosure', () => {
  it('states storage, model sends and provider retention on first run', async () => {
    stubWorkspace()
    renderDisclosure()
    expect(await screen.findByText(en['disclosure.title'])).toBeInTheDocument()
    expect(screen.getByText(en['disclosure.storage'])).toBeInTheDocument()
    expect(screen.getByText(en['disclosure.model'])).toBeInTheDocument()
    expect(screen.getByText(en['disclosure.retention'])).toBeInTheDocument()
  })

  it('does not gate the rest of the page while visible', async () => {
    stubWorkspace()
    renderDisclosure()
    expect(await screen.findByText(en['disclosure.title'])).toBeInTheDocument()
    expect(document.querySelector('[aria-modal="true"]')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'clicks:0' }))
    expect(screen.getByRole('button', { name: 'clicks:1' })).toBeInTheDocument()
  })

  it('stays dismissed for the same disclosure version', async () => {
    stubWorkspace(1)
    window.localStorage.setItem(DISCLOSURE_KEY, '1')
    renderDisclosure()
    await screen.findByRole('button', { name: 'clicks:0' })
    expect(screen.queryByText(en['disclosure.title'])).toBeNull()
  })

  it('shows again when the disclosure version changes', async () => {
    stubWorkspace(2)
    window.localStorage.setItem(DISCLOSURE_KEY, '1')
    renderDisclosure()
    expect(await screen.findByText(en['disclosure.title'])).toBeInTheDocument()
  })

  it('persists dismissal', async () => {
    stubWorkspace(1)
    renderDisclosure()
    fireEvent.click(await screen.findByRole('button', { name: en['disclosure.dismiss'] }))
    expect(screen.queryByText(en['disclosure.title'])).toBeNull()
    expect(window.localStorage.getItem(DISCLOSURE_KEY)).toBe('1')
  })

  it('still renders and dismisses when storage throws', async () => {
    stubWorkspace(1)
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('blocked')
    })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('blocked')
    })
    renderDisclosure()
    expect(await screen.findByText(en['disclosure.title'])).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: en['disclosure.dismiss'] }))
    expect(screen.queryByText(en['disclosure.title'])).toBeNull()
  })
})
