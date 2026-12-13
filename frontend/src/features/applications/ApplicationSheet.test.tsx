import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { ApplicationsPage } from './ApplicationsPage'

const APP_ID = '22222222-2222-4222-8222-222222222222'
const JOB_ID = '11111111-1111-4111-8111-111111111111'

const job = {
  id: JOB_ID,
  title: 'Data analyst',
  hiringCompany: 'Acme',
  status: 'manual',
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-01T02:00:00Z',
}

const application = {
  id: APP_ID,
  jobId: JOB_ID,
  job,
  status: 'interviewing',
  statusRevision: 2,
  deadline: '2026-12-01',
  notes: null,
  appliedAt: '2026-11-05T13:15:00Z',
  submittedCvVersionId: null,
  createdAt: '2026-11-01T02:00:00Z',
  updatedAt: '2026-11-15T03:02:00Z',
}

const events = [
  {
    id: 'e1',
    applicationId: APP_ID,
    actionId: 'act-1',
    fromStatus: 'saved',
    toStatus: 'applied',
    occurredAt: '2026-11-05T13:15:00Z',
    note: 'Applied on the careers site.',
    statusRevision: 1,
  },
  {
    id: 'e2',
    applicationId: APP_ID,
    actionId: 'act-2',
    fromStatus: 'applied',
    toStatus: 'interviewing',
    occurredAt: '2026-11-15T03:02:00Z',
    note: null,
    statusRevision: 2,
  },
]

describe('ApplicationSheet', () => {
  it('shows the attempt with the live Job, its status, deadline and history newest first', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    api.on('GET', '/cv-versions', () => ({ body: [] }))

    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    expect(within(sheet).getByText('Acme')).toBeInTheDocument()
    expect(within(sheet).getByLabelText('Deadline')).toHaveValue('2026-12-01')
    expect(within(sheet).getByLabelText('CV you submitted')).toHaveValue('')

    const history = await within(sheet).findByRole('list', { name: 'History' })
    const entries = within(history).getAllByRole('listitem')
    expect(entries[0]).toHaveTextContent('Applied to Interviewing')
    expect(entries[1]).toHaveTextContent('Saved to Applied')
    expect(entries[1]).toHaveTextContent('Applied on the careers site.')
    expect(entries[2]).toHaveTextContent('Started as Saved')
  })

  it('moves focus to its close button when it opens', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))

    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })

    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    expect(within(sheet).getByRole('button', { name: 'Close application' })).toHaveFocus()
  })

  it('returns focus to the row that opened it when it closes', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))

    renderAt(<ApplicationsPage />, { path: '/applications', routePattern: '/applications/:applicationId?' })

    const row = await screen.findByRole('button', { name: 'Data analyst' })
    row.focus()
    fireEvent.click(row)
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    fireEvent.click(within(sheet).getByRole('button', { name: 'Close application' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.getByRole('button', { name: 'Data analyst' })).toHaveFocus()
  })

  it('returns focus to the application’s row when it was opened by a direct link, with no opener', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))

    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId?' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    await screen.findByRole('button', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Close application' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.getByRole('button', { name: 'Data analyst' })).toHaveFocus()
  })

  it('closes with Escape, but leaves Escape to a confirmation dialog open over it', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))

    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId?' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Applied' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    fireEvent.keyDown(screen.getByRole('button', { name: 'Confirm applied' }), { key: 'Escape' })
    expect(screen.getByRole('dialog', { name: 'Data analyst' })).toBeInTheDocument()

    fireEvent.keyDown(within(sheet).getByLabelText('Note for this change (optional)'), { key: 'Escape' })
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Data analyst' })).not.toBeInTheDocument())
  })

  it('shows the cataloged not-found message inside the sheet when the attempt is gone', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({
      status: 404,
      body: { code: 'NOT_FOUND', title: 'Not Found', status: 404 },
    }))

    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })

    const sheet = await screen.findByRole('dialog', { name: 'Application' })
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('That record could not be found.')
    expect(within(sheet).getByRole('button', { name: 'Close application' })).toBeInTheDocument()
  })
})

describe('ApplicationSheet details', () => {
  const mockAttempt = (api: ReturnType<typeof installMockApi>) => {
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    api.on('PATCH', `/applications/${APP_ID}`, (req) => ({
      body: { ...application, ...(req.body as object) },
    }))
  }

  it('saves a changed deadline with a PATCH that carries only that field, and clears it with null', async () => {
    const api = installMockApi()
    mockAttempt(api)
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.change(within(sheet).getByLabelText('Deadline'), { target: { value: '2026-12-05' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ deadline: '2026-12-05' })

    fireEvent.change(within(sheet).getByLabelText('Deadline'), { target: { value: '' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1].body).toEqual({ deadline: null })
  })

  it('shows a notice and restores the saved deadline when the deadline PATCH fails', async () => {
    const api = installMockApi()
    mockAttempt(api)
    api.on('PATCH', `/applications/${APP_ID}`, () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Internal', status: 500, code: 'INTERNAL' },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.change(within(sheet).getByLabelText('Deadline'), { target: { value: '2026-12-05' } })

    expect(await within(sheet).findByRole('alert')).toBeInTheDocument()
    await waitFor(() => expect(within(sheet).getByLabelText('Deadline')).toHaveValue('2026-12-01'))
  })

  it('saves notes when the box is left, with a PATCH that carries only notes', async () => {
    const api = installMockApi()
    mockAttempt(api)
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    const notes = within(sheet).getByLabelText('Notes')
    fireEvent.change(notes, { target: { value: 'Referred by Ann' } })
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(0)
    fireEvent.blur(notes)

    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.find((r) => r.method === 'PATCH')?.body).toEqual({ notes: 'Referred by Ann' })
  })
})

describe('ApplicationSheet status change', () => {
  const statusBody = (req: { body: unknown }) => req.body as Record<string, unknown>

  it('records a status change as one action with no confirmation, and is disabled when nothing changed', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    api.on('POST', `/applications/${APP_ID}/status-actions`, (req) => ({
      body: {
        actionId: statusBody(req).actionId,
        eventId: '33333333-3333-4333-8333-333333333333',
        replayed: false,
        currentStatus: 'offer',
        statusRevision: 3,
      },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    const save = within(sheet).getByRole('button', { name: 'Save status change' })
    expect(save).toBeDisabled()

    fireEvent.click(within(sheet).getByRole('button', { name: 'Offer' }))
    fireEvent.change(within(sheet).getByLabelText('Note for this change (optional)'), {
      target: { value: 'Verbal offer' },
    })
    fireEvent.click(save)

    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1))
    const sent = statusBody(api.requests.find((r) => r.method === 'POST') as { body: unknown })
    expect(sent).toMatchObject({ expectedStatusRevision: 2, toStatus: 'offer', note: 'Verbal offer' })
    expect(typeof sent.actionId).toBe('string')
    expect(sent).not.toHaveProperty('confirmationToken')
  })

  it('keeps focus in the picker, on the new current status, once the change is saved', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    api.on('POST', `/applications/${APP_ID}/status-actions`, (req) => ({
      body: { actionId: statusBody(req).actionId, eventId: 'e3', replayed: false, currentStatus: 'offer', statusRevision: 3 },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Offer' }))
    const save = within(sheet).getByRole('button', { name: 'Save status change' })
    save.focus()
    fireEvent.click(save)

    await waitFor(() => expect(within(sheet).getByRole('button', { name: /^Offer/ })).toHaveFocus())
  })
})

describe('ApplicationSheet Applied confirmation', () => {
  const setup = () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    api.on('POST', `/applications/${APP_ID}/status-actions`, (req) => ({
      body: {
        actionId: (req.body as { actionId: string }).actionId,
        eventId: '33333333-3333-4333-8333-333333333333',
        replayed: false,
        currentStatus: 'applied',
        statusRevision: 3,
      },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    return api
  }

  it('sends nothing until Applied is confirmed, and Cancel or Escape sends nothing', async () => {
    const api = setup()
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Applied' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    const confirm = await screen.findByRole('dialog', { name: 'Mark as applied?' })
    expect(api.requests.filter((r) => r.method === 'POST' || r.path === '/confirmations/session')).toHaveLength(0)

    fireEvent.click(within(confirm).getByRole('button', { name: 'Cancel' }))
    expect(api.requests.filter((r) => r.method === 'POST' || r.path === '/confirmations/session')).toHaveLength(0)

    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    const again = await screen.findByRole('dialog', { name: 'Mark as applied?' })
    fireEvent(again, new Event('cancel', { cancelable: true }))
    expect(api.requests.filter((r) => r.method === 'POST' || r.path === '/confirmations/session')).toHaveLength(0)
  })

  it('on confirm, obtains a session and a token bound to the same action, then sends the action with that token', async () => {
    const api = setup()
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Applied' }))
    fireEvent.change(within(sheet).getByLabelText('Note for this change (optional)'), {
      target: { value: 'Sent by email' },
    })
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    const confirm = await screen.findByRole('dialog', { name: 'Mark as applied?' })
    fireEvent.click(within(confirm).getByRole('button', { name: 'Confirm applied' }))

    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST' && r.path === `/applications/${APP_ID}/status-actions`)).toHaveLength(1))
    const session = api.requests.find((r) => r.path === '/confirmations/session')
    expect(session?.headers.get('X-Nextora-Interaction')).toBe('browser')

    const issued = api.requests.find((r) => r.path === '/confirmations')
    expect(issued?.headers.get('X-CSRF-Token')).toBe('csrf-1')
    expect(issued?.body).toMatchObject({
      purpose: 'application_applied',
      resourceId: APP_ID,
      expectedRevision: 2,
      intent: { toStatus: 'applied', note: 'Sent by email' },
    })

    const action = api.requests.find((r) => r.path === `/applications/${APP_ID}/status-actions`)
    expect(action?.body).toMatchObject({ toStatus: 'applied', confirmationToken: 'tok-1' })
    expect((action?.body as { actionId: string }).actionId).toBe((issued?.body as { actionId: string }).actionId)
  })
})

describe('ApplicationSheet stale view', () => {
  it('shows the current status with no change, then sends a new action with the current revision on resubmit', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    let calls = 0
    api.on('POST', `/applications/${APP_ID}/status-actions`, (req) => {
      calls += 1
      const body = req.body as { actionId: string }
      if (calls === 1) {
        return {
          status: 409,
          body: { code: 'STATUS_STALE', title: 'Conflict', status: 409, currentStatus: 'offer', statusRevision: 3 },
        }
      }
      return {
        body: { actionId: body.actionId, eventId: '44444444-4444-4444-8444-444444444444', replayed: false, currentStatus: 'rejected', statusRevision: 4 },
      }
    })
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))

    const notice = await within(sheet).findByRole('alert')
    expect(notice).toHaveTextContent('This changed to Offer elsewhere. Review it, then try again.')
    expect(notice).toHaveTextContent('No change was made.')
    expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1)

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(2))

    const [first, second] = api.requests.filter((r) => r.method === 'POST').map((r) => r.body as { actionId: string; expectedStatusRevision: number })
    expect(second.expectedStatusRevision).toBe(3)
    expect(second.actionId).not.toBe(first.actionId)
  })

  it('refreshes the history with the other change when a stale action is refused, and resends nothing', async () => {
    const api = installMockApi()
    const otherChange = {
      id: 'e3',
      applicationId: APP_ID,
      actionId: 'act-other',
      fromStatus: 'interviewing',
      toStatus: 'offer',
      occurredAt: '2026-11-20T08:00:00Z',
      note: 'Recorded in another tab.',
      statusRevision: 3,
    }
    let history = events
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: history }))
    api.on('POST', `/applications/${APP_ID}/status-actions`, () => {
      history = [...events, otherChange]
      return {
        status: 409,
        body: { code: 'STATUS_STALE', title: 'Conflict', status: 409, currentStatus: 'offer', statusRevision: 3 },
      }
    })
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })
    const historyList = await within(sheet).findByRole('list', { name: 'History' })
    expect(within(historyList).getAllByRole('listitem')).toHaveLength(3)

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))

    await within(sheet).findByRole('alert')
    await waitFor(() => {
      const fresh = within(sheet).getByRole('list', { name: 'History' })
      expect(within(fresh).getAllByRole('listitem')[0]).toHaveTextContent('Interviewing to Offer')
    })
    const latest = within(sheet).getByRole('list', { name: 'History' })
    expect(within(latest).getAllByRole('listitem')[0]).toHaveTextContent('Recorded in another tab.')
    expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1)
  })
})

describe('ApplicationSheet lost response', () => {
  it('retries the same action unchanged and reports an already-recorded change without a second event', async () => {
    const api = installMockApi()
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
    let calls = 0
    api.on('POST', `/applications/${APP_ID}/status-actions`, (req) => {
      calls += 1
      const body = req.body as { actionId: string }
      if (calls === 1) {
        // The server records the change, but the response never reaches the browser.
        throw new Error('connection lost')
      }
      return {
        body: { actionId: body.actionId, eventId: '55555555-5555-4555-8555-555555555555', replayed: true, currentStatus: 'rejected', statusRevision: 3 },
      }
    })
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    fireEvent.click(await within(sheet).findByRole('button', { name: 'Try again' }))

    const notice = await within(sheet).findByRole('status')
    expect(notice).toHaveTextContent('Already done. Current status: Rejected.')
    expect(notice).toHaveTextContent('No new event was added.')

    const [first, retry] = api.requests.filter((r) => r.method === 'POST').map((r) => r.body)
    expect(retry).toEqual(first)
  })
})

describe('ApplicationSheet failures', () => {
  const baseMocks = (api: ReturnType<typeof installMockApi>) => {
    api.on('GET', '/applications', () => ({ body: [application] }))
    api.on('GET', `/applications/${APP_ID}`, () => ({ body: application }))
    api.on('GET', `/applications/${APP_ID}/events`, () => ({ body: events }))
  }

  it('explains an action-id conflict and sends the next change with a new action id', async () => {
    const api = installMockApi()
    baseMocks(api)
    let calls = 0
    api.on('POST', `/applications/${APP_ID}/status-actions`, () => {
      calls += 1
      if (calls === 1) {
        return { status: 409, body: { code: 'ACTION_ID_CONFLICT', title: 'Conflict', status: 409 } }
      }
      return { body: { actionId: 'x', eventId: null, replayed: false, currentStatus: 'rejected', statusRevision: 3 } }
    })
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    expect(await within(sheet).findByRole('alert')).toHaveTextContent(
      'This change was already sent with other details. Review it and send again.',
    )

    fireEvent.click(within(sheet).getByRole('button', { name: 'Rejected' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(2))
    const [first, second] = api.requests.filter((r) => r.method === 'POST').map((r) => r.body as { actionId: string })
    expect(second.actionId).not.toBe(first.actionId)
  })

  it('explains that the confirmation was not accepted, and the next Applied attempt is approved again', async () => {
    const api = installMockApi()
    baseMocks(api)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    api.on('POST', `/applications/${APP_ID}/status-actions`, () => ({
      status: 409,
      body: { code: 'CONFIRMATION_REQUIRED', title: 'Conflict', status: 409 },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Applied' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Confirm applied' }))

    expect(await within(sheet).findByRole('alert')).toHaveTextContent(
      'The confirmation was not accepted or has expired. Try again.',
    )
    expect(api.requests.filter((r) => r.path === '/confirmations')).toHaveLength(1)
  })

  it('shows that the browser must be used, and sends no status action, when the session is refused', async () => {
    const api = installMockApi()
    baseMocks(api)
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({
      status: 403,
      body: { code: 'INTERACTION_REQUIRED', title: 'Forbidden', status: 403 },
    }))
    renderAt(<ApplicationsPage />, { path: `/applications/${APP_ID}`, routePattern: '/applications/:applicationId' })
    const sheet = await screen.findByRole('dialog', { name: 'Data analyst' })

    fireEvent.click(within(sheet).getByRole('button', { name: 'Applied' }))
    fireEvent.click(within(sheet).getByRole('button', { name: 'Save status change' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Confirm applied' }))

    expect(await screen.findByText('Open Nextora in this browser to continue.')).toBeInTheDocument()
    expect(api.requests.filter((r) => r.path === `/applications/${APP_ID}/status-actions`)).toHaveLength(0)
  })
})
