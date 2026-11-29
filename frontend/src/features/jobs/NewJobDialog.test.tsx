import { fireEvent, screen, waitFor } from '@testing-library/react'
import { vi } from 'vitest'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { JobsPage } from './JobsPage'
import { NewJobDialog } from './NewJobDialog'

const existing = {
  id: '11111111-1111-4111-8111-111111111111',
  title: 'Analyst',
  status: 'manual',
  createdAt: '2026-11-20T08:00:00Z',
  updatedAt: '2026-11-20T08:00:00Z',
}

const pastedText = '第一行 數據分析\n\n  Indented line with trailing space  \n<b>literal</b>'

describe('New job from the Jobs page', () => {
  it('opens the New job dialog from the Jobs header', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [existing] }))

    renderAt(<JobsPage />)
    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))

    expect(await screen.findByRole('dialog', { name: 'New job' })).toBeInTheDocument()
  })
})

describe('NewJobDialog paste save', () => {
  it('checks for duplicates, then saves the exact pasted text and no other request', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [] }))
    api.on('POST', '/jobs/duplicate-check', () => ({ body: { duplicates: [] } }))
    api.on('POST', '/jobs', ({ body }) => ({
      status: 201,
      body: {
        job: { ...(body as object), id: '22222222-2222-4222-8222-222222222222', status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z' },
        possibleDuplicates: [],
      },
    }))

    renderAt(<NewJobDialog open onClose={() => {}} />)

    fireEvent.change(screen.getByRole('textbox', { name: 'Job text (required)' }), {
      target: { value: pastedText },
    })
    fireEvent.change(screen.getByRole('textbox', { name: 'Source link (optional)' }), {
      target: { value: 'https://example.test/ad' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    await waitFor(() =>
      expect(api.requests.filter((r) => r.method === 'POST').map((r) => r.path)).toEqual([
        '/jobs/duplicate-check',
        '/jobs',
      ]),
    )
    const posts = api.requests.filter((r) => r.method === 'POST')
    expect(posts[0].body).toEqual({ rawText: pastedText })
    expect(posts[1].body).toMatchObject({ rawText: pastedText, sourceUrl: 'https://example.test/ad' })
    // Only the two Job writes were requested; the source link was never fetched.
    expect(api.requests.every((r) => r.path === '/jobs' || r.path === '/jobs/duplicate-check' || r.method === 'GET')).toBe(true)
  })
})

describe('NewJobDialog duplicate warning', () => {
  it('warns about an identical Job without creating it until the Candidate chooses to save anyway', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [] }))
    let checks = 0
    api.on('POST', '/jobs/duplicate-check', () => {
      checks += 1
      return { body: { duplicates: [existing] } }
    })
    api.on('POST', '/jobs', ({ body }) => ({
      status: 201,
      body: {
        job: { ...(body as object), id: '33333333-3333-4333-8333-333333333333', status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z' },
        possibleDuplicates: [existing],
      },
    }))

    renderAt(<NewJobDialog open onClose={() => {}} />)
    fireEvent.change(screen.getByRole('textbox', { name: 'Job text (required)' }), { target: { value: pastedText } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Looks identical to Analyst')
    expect(api.requests.some((r) => r.method === 'POST' && r.path === '/jobs')).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Save anyway' }))

    await waitFor(() =>
      expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/jobs')).toHaveLength(1),
    )
    const created = api.requests.find((r) => r.method === 'POST' && r.path === '/jobs')
    expect(created?.body).toEqual({ rawText: pastedText })
    expect(checks).toBe(1)
  })

  it('clears the warning as soon as the text changes', async () => {
    const api = installMockApi()
    api.on('POST', '/jobs/duplicate-check', () => ({ body: { duplicates: [existing] } }))

    renderAt(<NewJobDialog open onClose={() => {}} />)
    const text = screen.getByRole('textbox', { name: 'Job text (required)' })
    fireEvent.change(text, { target: { value: pastedText } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))
    expect(await screen.findByRole('alert')).toBeInTheDocument()

    fireEvent.change(text, { target: { value: pastedText + ' edited' } })

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('NewJobDialog draft', () => {
  const dialogText = () => screen.getByRole('textbox', { name: 'Job text (required)' })

  it('keeps the pasted text after Open it, and offers to restore or discard it', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [existing] }))
    api.on('POST', '/jobs/duplicate-check', () => ({ body: { duplicates: [existing] } }))

    renderAt(<JobsPage />)
    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))
    fireEvent.change(dialogText(), { target: { value: pastedText } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Open it' }))

    expect(api.requests.some((r) => r.method === 'POST' && r.path === '/jobs')).toBe(false)

    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))
    expect(dialogText()).toHaveValue(pastedText)
    expect(screen.getByText('Your earlier draft is still here.')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Discard draft' }))
    expect(dialogText()).toHaveValue('')
  })

  it('clears the draft once the Job is saved', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [existing] }))
    api.on('POST', '/jobs/duplicate-check', () => ({ body: { duplicates: [] } }))
    api.on('POST', '/jobs', ({ body }) => ({
      status: 201,
      body: { job: { ...(body as object), id: '44444444-4444-4444-8444-444444444444', status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z' }, possibleDuplicates: [] },
    }))

    renderAt(<JobsPage />)
    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))
    fireEvent.change(dialogText(), { target: { value: pastedText } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))
    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST' && r.path === '/jobs')).toBe(true))

    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))
    expect(dialogText()).toHaveValue('')
  })

  it('never writes the draft to browser storage', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [existing] }))
    api.on('POST', '/jobs/duplicate-check', () => ({ body: { duplicates: [existing] } }))
    const setItem = vi.spyOn(Storage.prototype, 'setItem')

    renderAt(<JobsPage />)
    fireEvent.click(await screen.findByRole('button', { name: 'New job' }))
    fireEvent.change(dialogText(), { target: { value: pastedText } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Open it' }))

    expect(setItem).not.toHaveBeenCalled()
  })
})

describe('NewJobDialog manual entry', () => {
  it('saves a title-only Job without a duplicate check', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [] }))
    api.on('POST', '/jobs', ({ body }) => ({
      status: 201,
      body: { job: { ...(body as object), id: '55555555-5555-4555-8555-555555555555', status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z' }, possibleDuplicates: [] },
    }))

    renderAt(<NewJobDialog open onClose={() => {}} />)
    fireEvent.click(screen.getByRole('button', { name: 'Enter manually' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Job title' }), { target: { value: 'Tracker role' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST' && r.path === '/jobs')).toBe(true))
    expect(api.requests.some((r) => r.path === '/jobs/duplicate-check')).toBe(false)
    expect(api.requests.find((r) => r.path === '/jobs')?.body).toEqual({ fields: { title: 'Tracker role' } })
  })

  it('saves a company-only Job with no title, without a duplicate check', async () => {
    const api = installMockApi()
    api.on('GET', '/jobs', () => ({ body: [] }))
    api.on('POST', '/jobs', ({ body }) => ({
      status: 201,
      body: { job: { ...(body as object), id: '66666666-6666-4666-8666-666666666666', status: 'manual', createdAt: '2026-11-20T08:00:00Z', updatedAt: '2026-11-20T08:00:00Z' }, possibleDuplicates: [] },
    }))

    renderAt(<NewJobDialog open onClose={() => {}} />)
    fireEvent.click(screen.getByRole('button', { name: 'Enter manually' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Hiring company' }), { target: { value: 'Acme' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST' && r.path === '/jobs')).toBe(true))
    expect(api.requests.some((r) => r.path === '/jobs/duplicate-check')).toBe(false)
    expect(api.requests.find((r) => r.path === '/jobs')?.body).toEqual({ fields: { hiringCompany: 'Acme' } })
  })

  it('asks for at least one detail locally when every manual field is blank, and sends nothing', async () => {
    const api = installMockApi()

    renderAt(<NewJobDialog open onClose={() => {}} />)
    fireEvent.click(screen.getByRole('button', { name: 'Enter manually' }))
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    expect(await screen.findByText('Enter at least one detail about the job: title, company, district, deadline or work mode.')).toBeInTheDocument()
    expect(api.requests).toHaveLength(0)
  })

  it('shows a server validation error beside the source link and keeps what was entered', async () => {
    const api = installMockApi()
    api.on('POST', '/jobs', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'sourceUrl', code: 'INVALID_URL' }],
      },
    }))

    renderAt(<NewJobDialog open onClose={() => {}} />)
    fireEvent.click(screen.getByRole('button', { name: 'Enter manually' }))
    fireEvent.change(screen.getByRole('textbox', { name: 'Job title' }), { target: { value: 'Tracker role' } })
    fireEvent.change(screen.getByRole('textbox', { name: 'Source link (optional)' }), { target: { value: 'ftp://nope' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save job' }))

    expect(await screen.findByText('Enter a web address that starts with http:// or https://.')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: 'Job title' })).toHaveValue('Tracker role')
  })
})
