import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobsPage } from './JobsPage'

const summary = (overrides: Record<string, unknown>) => ({
  id: '11111111-1111-4111-8111-111111111111',
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
  ...overrides,
})

describe('JobsPage eligibility counts', () => {
  const summaryWith = (id: string, conflictCount: number, unknownCount: number) =>
    summary({
      id,
      title: `Job ${id}`,
      eligibilitySummary: { conflictCount, unknownCount, rulesVersion: 'v1', assessmentDate: '2026-11-20' },
    })

  it('shows conflict and unknown counts from the list summary', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [summaryWith('a', 1, 2)] }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByText('1 conflict')).toBeInTheDocument()
    expect(within(table).getByText('2 unknown')).toBeInTheDocument()
  })

  it('says so when a Job has no conflicts or unknowns', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [summaryWith('a', 0, 0)] }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByText('No conflicts or unknowns')).toBeInTheDocument()
  })
})

describe('JobsPage list', () => {
  it('lists each saved Job with its title, company and deadline', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({
      body: [
        summary({ id: 'a', title: 'Analyst', hiringCompany: 'Acme', deadline: '2026-12-01' }),
        summary({ id: 'b', hiringCompany: 'Beta' }),
      ],
    }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByRole('button', { name: 'Analyst' })).toBeInTheDocument()
    expect(within(table).getByText('Acme')).toBeInTheDocument()
    expect(within(table).getByRole('button', { name: 'Untitled job' })).toBeInTheDocument()
  })

  it('shows a deadline as a formatted date with its hint, and an undated Job as No deadline', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({
      body: [
        summary({ id: 'a', title: 'Analyst', deadline: '2020-01-01' }),
        summary({ id: 'b', title: 'Clerk' }),
      ],
    }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByText('1 Jan 2020')).toBeInTheDocument()
    expect(within(table).getByText('overdue by', { exact: false })).toBeInTheDocument()
    expect(within(table).queryByText('2020-01-01')).not.toBeInTheDocument()
    expect(within(table).getByText('No deadline')).toBeInTheDocument()
  })

  it('offers a New job action when there are no Jobs yet', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [] }))

    renderAt(<JobsPage />)

    expect(await screen.findByRole('heading', { name: 'No jobs yet' })).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'New job' }).length).toBeGreaterThan(0)
  })

  it('marks the list busy while the Jobs are loading', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => new Promise<Response>(() => {}))

    renderAt(<JobsPage />)

    const region = await screen.findByRole('region', { name: 'Loading your jobs…' })
    expect(region).toHaveAttribute('aria-busy', 'true')
    await waitFor(() => expect(api.requests).toHaveLength(1))
  })
})

describe('JobsPage search and sort', () => {
  const twoJobs = () => [
    summary({ id: 'a', title: 'Data analyst', hiringCompany: 'Acme', district: 'Central', deadline: '2026-12-20', createdAt: '2026-11-01T00:00:00Z' }),
    summary({ id: 'b', title: '數據分析員', hiringCompany: '港灣公司', district: 'Kowloon Bay', deadline: '2026-12-01', createdAt: '2026-11-10T00:00:00Z' }),
    summary({ id: 'c', title: 'Field researcher', hiringCompany: 'Beta', district: 'Tsuen Wan', createdAt: '2026-11-15T00:00:00Z' }),
  ]

  const rowTitles = () =>
    screen
      .getAllByRole('row')
      .slice(1)
      .map((row) => within(row).getAllByRole('button')[0].textContent)

  it('filters by title, company or district, including Chinese text unchanged', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: twoJobs() }))
    renderAt(<JobsPage />)
    await screen.findByRole('table', { name: 'Jobs' })

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search jobs' }), { target: { value: '數據' } })
    expect(rowTitles()).toEqual(['數據分析員'])

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search jobs' }), { target: { value: 'tsuen' } })
    expect(rowTitles()).toEqual(['Field researcher'])
  })

  it('explains when nothing matches and clears the search from there', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: twoJobs() }))
    renderAt(<JobsPage />)
    await screen.findByRole('table', { name: 'Jobs' })

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search jobs' }), { target: { value: 'zzz' } })
    expect(screen.getByRole('heading', { name: 'No jobs match' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Clear search' }))
    expect(rowTitles()).toHaveLength(3)
  })

  it('sorts by deadline soonest first with undated Jobs last, by default', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: twoJobs() }))
    renderAt(<JobsPage />)
    await screen.findByRole('table', { name: 'Jobs' })

    expect(rowTitles()).toEqual(['數據分析員', 'Data analyst', 'Field researcher'])
  })

  it('sorts by recently added and by title A to Z', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: twoJobs() }))
    renderAt(<JobsPage />)
    await screen.findByRole('table', { name: 'Jobs' })

    fireEvent.change(screen.getByRole('combobox', { name: 'Sort by' }), { target: { value: 'recent' } })
    expect(rowTitles()).toEqual(['Field researcher', '數據分析員', 'Data analyst'])

    fireEvent.change(screen.getByRole('combobox', { name: 'Sort by' }), { target: { value: 'title' } })
    // Order follows the locale collator, so the expected order is derived from it rather than hard-coded.
    const titles = ['Data analyst', 'Field researcher', '數據分析員']
    expect(rowTitles()).toEqual([...titles].sort((x, y) => x.localeCompare(y)))
  })
})

describe('JobsPage failure', () => {
  it('shows the cataloged message and retries the list from the same screen', async () => {
    const api = installMockApi()
    let attempts = 0
    api.on('GET', '/jobs', () => {
      attempts += 1
      if (attempts === 1) {
        return { status: 500, body: { type: 'about:blank', title: 'Internal', status: 500, code: 'INTERNAL' } }
      }
      return { body: [summary({ id: 'a', title: 'Analyst' })] }
    })

    renderAt(<JobsPage />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Try again.')
    expect(screen.queryByRole('table', { name: 'Jobs' })).not.toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByRole('button', { name: 'Analyst' })).toBeInTheDocument()
    expect(attempts).toBe(2)
  })
})

describe('JobsPage evidence fit and poster', () => {
  const fitWith = (id: string, state: string) =>
    summary({
      id,
      title: `Job ${id}`,
      eligibilitySummary: { conflictCount: 0, unknownCount: 0, rulesVersion: 'v1', assessmentDate: '2026-11-20' },
      fitSummary: { state },
    })

  it('shows the Evidence fit state of each Job from the list summary', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({
      body: [fitWith('a', 'not_run'), fitWith('b', 'current'), fitWith('c', 'stale'), fitWith('d', 'unable_to_assess')],
    }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByRole('columnheader', { name: 'Evidence fit' })).toBeInTheDocument()
    expect(within(table).getByText('Not run')).toBeInTheDocument()
    expect(within(table).getByText('Current')).toBeInTheDocument()
    expect(within(table).getByText('Stale')).toBeInTheDocument()
    expect(within(table).getByText('Unable to assess')).toBeInTheDocument()
  })

  it('says Not ready, not Unable to assess, when a Job has nothing to compare yet', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [fitWith('a', 'missing_inputs')] }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByText('Not ready')).toBeInTheDocument()
    expect(within(table).queryByText('Unable to assess')).not.toBeInTheDocument()
  })

  it('shows the poster under the company only when the poster is a different party', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({
      body: [
        summary({ id: 'a', title: 'Analyst', hiringCompany: 'Acme', posterName: 'Talent Co' }),
        summary({ id: 'b', title: 'Clerk', hiringCompany: 'Beta', posterName: 'Beta' }),
      ],
    }))

    renderAt(<JobsPage />)

    const table = await screen.findByRole('table', { name: 'Jobs' })
    expect(within(table).getByText('Posted by Talent Co')).toBeInTheDocument()
    expect(within(table).queryByText('Posted by Beta')).not.toBeInTheDocument()
  })
})
