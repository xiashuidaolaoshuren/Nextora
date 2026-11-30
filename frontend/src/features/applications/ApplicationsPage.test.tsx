import { fireEvent, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { ApplicationsPage } from './ApplicationsPage'
import { todayInHongKong } from '../common/dates'

const JOB_ID = '11111111-1111-4111-8111-111111111111'

const jobSummary = (overrides: Record<string, unknown>) => ({
  id: JOB_ID,
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
  ...overrides,
})

const application = (overrides: Record<string, unknown>) => ({
  id: 'a1',
  jobId: JOB_ID,
  job: jobSummary({ title: 'Data analyst', hiringCompany: 'Acme' }),
  status: 'interviewing',
  statusRevision: 2,
  deadline: '2026-12-01',
  notes: null,
  appliedAt: null,
  submittedCvVersionId: null,
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-12T01:00:00Z',
  ...overrides,
})

describe('ApplicationsPage list', () => {
  it('lists each attempt with its Job, status, unknown CV and deadline', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({
      body: [application({ id: 'a1' }), application({ id: 'a2', status: 'saved', deadline: null })],
    }))

    renderAt(<ApplicationsPage />)

    const table = await screen.findByRole('table', { name: 'Applications' })
    expect(within(table).getAllByRole('button', { name: 'Data analyst' })).toHaveLength(2)
    expect(within(table).getByText('Interviewing')).toBeInTheDocument()
    expect(within(table).getByText('Saved')).toBeInTheDocument()
    expect(within(table).getAllByText('Unknown').length).toBeGreaterThan(0)
    expect(within(table).getByText('1 Dec 2026')).toBeInTheDocument()
    expect(within(table).getByText('No deadline')).toBeInTheDocument()
  })

  it('offers a way to start an application when there are none yet', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [] }))

    renderAt(<ApplicationsPage />)

    expect(await screen.findByRole('heading', { name: 'No applications yet' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Go to Jobs' })).toBeInTheDocument()
  })

  it('marks the list busy while the attempts are loading', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => new Promise<Response>(() => {}))

    renderAt(<ApplicationsPage />)

    const region = await screen.findByRole('region', { name: 'Loading your applications…' })
    expect(region).toHaveAttribute('aria-busy', 'true')
    expect(api.requests.filter((r) => r.path === '/applications')).toHaveLength(1)
  })
})

describe('ApplicationsPage failure', () => {
  it('shows a cataloged message and retries the list when it fails', async () => {
    const api = installMockApi()
    let attempts = 0
    api.on('GET', '/applications', () => {
      attempts += 1
      return attempts === 1
        ? { status: 500, body: { code: 'UNEXPECTED', title: 'Server error', status: 500 } }
        : { body: [application({ id: 'a1' })] }
    })

    renderAt(<ApplicationsPage />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Try again.')
    screen.getByRole('button', { name: 'Try again' }).click()
    expect(await screen.findByRole('table', { name: 'Applications' })).toBeInTheDocument()
    expect(attempts).toBe(2)
  })
})

describe('ApplicationsPage search, filter and sort', () => {
  const threeAttempts = () => [
    application({
      id: 'a1',
      job: jobSummary({ title: 'Data analyst', hiringCompany: 'Acme' }),
      status: 'interviewing',
      deadline: '2026-12-20',
      updatedAt: '2026-11-10T01:00:00Z',
    }),
    application({
      id: 'a2',
      job: jobSummary({ title: '數據分析員', hiringCompany: '港灣公司' }),
      status: 'offer',
      deadline: '2026-12-01',
      updatedAt: '2026-11-15T01:00:00Z',
    }),
    application({
      id: 'a3',
      job: jobSummary({ title: 'Field researcher', hiringCompany: 'Beta' }),
      status: 'saved',
      deadline: null,
      updatedAt: '2026-11-20T01:00:00Z',
    }),
  ]

  const rowTitles = (table: HTMLElement) =>
    within(table)
      .getAllByRole('row')
      .slice(1)
      .map((row) => within(row).getAllByRole('button')[0].textContent)

  it('filters by a company or job title fragment in English and Chinese', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: threeAttempts() }))
    renderAt(<ApplicationsPage />)
    const table = await screen.findByRole('table', { name: 'Applications' })

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search applications' }), { target: { value: 'beta' } })
    expect(rowTitles(table)).toEqual(['Field researcher'])

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search applications' }), { target: { value: '分析' } })
    expect(rowTitles(table)).toEqual(['數據分析員'])
  })

  it('filters by status', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: threeAttempts() }))
    renderAt(<ApplicationsPage />)
    const table = await screen.findByRole('table', { name: 'Applications' })

    fireEvent.change(screen.getByRole('combobox', { name: 'Status' }), { target: { value: 'offer' } })
    expect(rowTitles(table)).toEqual(['數據分析員'])
  })

  it('sorts by the soonest deadline with undated attempts last, and by recent update', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: threeAttempts() }))
    renderAt(<ApplicationsPage />)
    const table = await screen.findByRole('table', { name: 'Applications' })

    expect(rowTitles(table)).toEqual(['數據分析員', 'Data analyst', 'Field researcher'])

    fireEvent.change(screen.getByRole('combobox', { name: 'Sort by' }), { target: { value: 'recent' } })
    expect(rowTitles(table)).toEqual(['Field researcher', '數據分析員', 'Data analyst'])
  })

  it('explains when nothing matches and clears the filters', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: threeAttempts() }))
    renderAt(<ApplicationsPage />)
    await screen.findByRole('table', { name: 'Applications' })

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search applications' }), { target: { value: 'zzz' } })
    expect(screen.getByRole('heading', { name: 'No applications match' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
    expect(screen.getByRole('table', { name: 'Applications' })).toBeInTheDocument()
  })
})

describe('ApplicationsPage new application', () => {
  it('opens the New application dialog from the page when a Job exists', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('GET', '/jobs', () => ({ body: [jobSummary({ title: 'Data analyst', hiringCompany: 'Acme' })] }))

    renderAt(<ApplicationsPage />)

    fireEvent.click(await screen.findByRole('button', { name: 'New application' }))
    const dialog = await screen.findByRole('dialog', { name: 'New application' })
    expect(dialog).toHaveAttribute('open')
  })
})

describe('ApplicationsPage deadline hints', () => {
  it('says how far an overdue deadline is past, in words as well as by its place in the table', async () => {
    const yesterday = todayInHongKong(new Date(Date.now() - 86_400_000))
    const api = installMockApi()
    api.on('GET', '/applications', () => ({
      body: [application({ id: 'late', deadline: yesterday })],
    }))

    renderAt(<ApplicationsPage />)

    const table = await screen.findByRole('table', { name: 'Applications' })
    expect(within(table).getByText('overdue by 1 day')).toBeInTheDocument()
  })
})
