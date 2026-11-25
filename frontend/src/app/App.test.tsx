import { fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import en from '../i18n/catalogs/en.json'
import { App } from './App'

function stubWorkspace() {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          storage: 'local',
          model: { available: false },
          disclosureVersion: 1,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    ),
  )
}

function renderAt(path: string) {
  window.history.pushState({}, '', path)
  return render(<App />)
}

beforeEach(() => {
  window.localStorage.clear()
  stubWorkspace()
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('App navigation', () => {
  it('groups Workflow and Your records links, with Jobs current at the root', async () => {
    renderAt('/')
    const nav = screen.getByRole('navigation', { name: en['shell.nav.mainLabel'] })
    expect(within(nav).getByText(en['shell.nav.groupWorkflow'])).toBeInTheDocument()
    expect(within(nav).getByText(en['shell.nav.groupRecords'])).toBeInTheDocument()
    expect(within(nav).getByRole('link', { name: en['shell.nav.jobs'] })).toHaveAttribute(
      'aria-current',
      'page',
    )
    for (const [label, href] of [
      ['shell.nav.applications', '/applications'],
      ['shell.nav.evidence', '/evidence'],
      ['shell.nav.cvs', '/cvs'],
      ['shell.nav.profile', '/profile'],
    ] as const) {
      const link = within(nav).getByRole('link', { name: en[label] })
      expect(link).toHaveAttribute('href', href)
      expect(link).not.toHaveAttribute('aria-current')
      expect(link.tabIndex).toBe(0)
    }
    await screen.findByText(en['jobs.description'])
  })

  it('marks the current page when arriving on another route', async () => {
    renderAt('/evidence')
    const nav = screen.getByRole('navigation', { name: en['shell.nav.mainLabel'] })
    expect(within(nav).getByRole('link', { name: en['shell.nav.evidence'] })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(within(nav).getByRole('link', { name: en['shell.nav.jobs'] })).not.toHaveAttribute(
      'aria-current',
    )
    await screen.findByRole('heading', { level: 1, name: en['evidence.title'] })
  })

  it('navigates when a nav link is activated', async () => {
    renderAt('/')
    await screen.findByRole('heading', { level: 1, name: en['jobs.title'] })
    const nav = screen.getByRole('navigation', { name: en['shell.nav.mainLabel'] })
    fireEvent.click(within(nav).getByRole('link', { name: en['shell.nav.cvs'] }))
    expect(await screen.findByRole('heading', { level: 1, name: en['cvs.title'] })).toBeInTheDocument()
  })

  it('renders each feature page with its header and an empty mount point', async () => {
    for (const [path, title, description, mount] of [
      ['/', 'jobs', 'jobs', 'jobs'],
      ['/applications', 'applications', 'applications', 'applications'],
      ['/evidence', 'evidence', 'evidence', 'evidence'],
      ['/cvs', 'cvs', 'cvs', 'cvs'],
      ['/profile', 'profile', 'profile', 'profile'],
    ] as const) {
      const view = renderAt(path)
      expect(
        await screen.findByRole('heading', {
          level: 1,
          name: en[`${title}.title` as keyof typeof en],
        }),
      ).toBeInTheDocument()
      expect(screen.getByText(en[`${description}.description` as keyof typeof en])).toBeInTheDocument()
      expect(document.querySelector(`[data-mount="${mount}"]`)).toBeInTheDocument()
      view.unmount()
    }
  })

  it('shows a not-found page with a way back for an unknown route', async () => {
    renderAt('/nope')
    expect(
      await screen.findByRole('heading', { level: 1, name: en['notFound.title'] }),
    ).toBeInTheDocument()
    expect(screen.getByText(en['notFound.description'])).toBeInTheDocument()
    fireEvent.click(screen.getByRole('link', { name: en['notFound.backToJobs'] }))
    expect(await screen.findByRole('heading', { level: 1, name: en['jobs.title'] })).toBeInTheDocument()
  })

  it('keeps the bottom-right corner free of corner controls', async () => {
    renderAt('/')
    await screen.findByRole('heading', { level: 1, name: en['jobs.title'] })
    const app = document.querySelector('.app')
    expect(app?.children).toHaveLength(2)
    const fixed = Array.from(document.querySelectorAll<HTMLElement>('[style]')).filter(
      (element) => /position\s*:\s*fixed/.test(element.getAttribute('style') ?? ''),
    )
    expect(fixed).toEqual([])
    expect(document.querySelector('.toast-root, [data-corner], [data-agent]')).toBeNull()
  })
})
