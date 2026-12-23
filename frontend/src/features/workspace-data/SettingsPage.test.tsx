import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { IntlProvider } from 'react-intl'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import en from '../../i18n/catalogs/en.json'
import { pseudoLocalize } from '../../i18n/pseudo'
import { installMockApi, type MockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { SettingsPage } from './SettingsPage'

let api: MockApi

function crc32(bytes: Uint8Array): number {
  let crc = 0xffffffff
  for (const byte of bytes) {
    crc ^= byte
    for (let i = 0; i < 8; i += 1) crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1))
  }
  return (crc ^ 0xffffffff) >>> 0
}

function makeZip(entries: [string, string][]) {
  const encoder = new TextEncoder()
  const locals: Uint8Array[] = []
  const centrals: Uint8Array[] = []
  const localEnds: number[] = []
  let offset = 0
  for (const [name, content] of entries) {
    const nameBytes = encoder.encode(name)
    const data = encoder.encode(content)
    const checksum = crc32(data)
    const local = new Uint8Array(30 + nameBytes.length + data.length)
    const lv = new DataView(local.buffer)
    lv.setUint32(0, 0x04034b50, true)
    lv.setUint16(4, 20, true)
    lv.setUint16(6, 0, true)
    lv.setUint16(8, 0, true)
    lv.setUint16(10, 0, true)
    lv.setUint16(12, 0, true)
    lv.setUint32(14, checksum, true)
    lv.setUint32(18, data.length, true)
    lv.setUint32(22, data.length, true)
    lv.setUint16(26, nameBytes.length, true)
    lv.setUint16(28, 0, true)
    local.set(nameBytes, 30)
    local.set(data, 30 + nameBytes.length)
    const central = new Uint8Array(46 + nameBytes.length)
    const cv = new DataView(central.buffer)
    cv.setUint32(0, 0x02014b50, true)
    cv.setUint16(4, 20, true)
    cv.setUint16(6, 20, true)
    cv.setUint16(8, 0, true)
    cv.setUint16(10, 0, true)
    cv.setUint16(12, 0, true)
    cv.setUint16(14, 0, true)
    cv.setUint32(16, checksum, true)
    cv.setUint32(20, data.length, true)
    cv.setUint32(24, data.length, true)
    cv.setUint16(28, nameBytes.length, true)
    cv.setUint16(30, 0, true)
    cv.setUint16(32, 0, true)
    cv.setUint16(34, 0, true)
    cv.setUint16(36, 0, true)
    cv.setUint32(38, 0, true)
    cv.setUint32(42, offset, true)
    central.set(nameBytes, 46)
    locals.push(local)
    centrals.push(central)
    offset += local.length
    localEnds.push(offset)
  }
  const centralOffset = offset
  const centralSize = centrals.reduce((total, central) => total + central.length, 0)
  const eocd = new Uint8Array(22)
  const ev = new DataView(eocd.buffer)
  ev.setUint32(0, 0x06054b50, true)
  ev.setUint16(8, entries.length, true)
  ev.setUint16(10, entries.length, true)
  ev.setUint32(12, centralSize, true)
  ev.setUint32(16, centralOffset, true)
  const bytes = new Uint8Array(centralOffset + centralSize + eocd.length)
  let at = 0
  for (const local of locals) {
    bytes.set(local, at)
    at += local.length
  }
  for (const central of centrals) {
    bytes.set(central, at)
    at += central.length
  }
  bytes.set(eocd, at)
  return { bytes, localEnds }
}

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

async function readyDeleteTrigger(name = 'Delete all local data…') {
  const trigger = screen.getByRole('button', { name })
  await waitFor(() => {
    expect(trigger).not.toBeDisabled()
    expect(trigger).not.toHaveAttribute('aria-disabled', 'true')
  })
  return trigger
}

async function openDeleteDialog(
  triggerName = 'Delete all local data…',
  title = 'Delete all local data?',
) {
  const trigger = await readyDeleteTrigger(triggerName)
  fireEvent.click(trigger)
  return screen.getByRole('dialog', { name: title })
}

describe('portable export', () => {
  it('downloads one ZIP named for v1 and states that it is not a restore', async () => {
    const archive = makeZip([['manifest.json', '{"formatVersion":1}']]).bytes
    api.on('GET', '/workspace/export', () => new Response(archive, {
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
    const dialog = await openDeleteDialog()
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

  it.each([
    ['pending', { state: 'pending', generation: '5' }],
    ['ready at a new generation', { state: 'ready', generation: '5' }],
  ])('refuses confirmation when deletion becomes %s before the dialog is confirmed', async (_name, changed) => {
    let status = { state: 'ready', generation: '4' }
    api.on('GET', '/workspace/delete-all', () => ({ body: status }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok-1' } }))
    api.on('POST', '/workspace/delete-all', () => ({ status: 202, body: { state: 'pending', generation: '6' } }))

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const dialog = await openDeleteDialog()
    status = changed
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))

    expect(await within(dialog).findByRole('alert')).toBeInTheDocument()
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')).toHaveLength(0)
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toHaveLength(0)
  })
})

describe('delete-all refusal', () => {
  it('does not dismiss or resubmit while deletion approval is in flight', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    let release = () => {}
    const held = new Promise<void>((resolve) => { release = resolve })
    api.on('POST', '/confirmations', async () => {
      await held
      return { body: { confirmationToken: 'tok-1' } }
    })
    api.on('POST', '/workspace/delete-all', () => ({ status: 202, body: { state: 'pending', generation: '5' } }))

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const dialog = await openDeleteDialog()
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    const confirm = within(dialog).getByRole('button', { name: 'Delete everything' })
    confirm.focus()
    fireEvent.click(confirm)

    expect(await within(dialog).findByRole('status')).toHaveTextContent(/cannot cancel/i)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    fireEvent.click(within(dialog).getByRole('button', { name: 'Close' }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    fireEvent(dialog, new Event('cancel', { cancelable: true }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(dialog.contains(document.activeElement)).toBe(true)
    fireEvent.click(confirm)
    await new Promise((resolve) => setTimeout(resolve, 20))
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')).toHaveLength(1)
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toHaveLength(0)

    release()
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    await waitFor(() =>
      expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toHaveLength(1),
    )
  })

  it('allows dismissal again when the deletion submission is refused', async () => {
    api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '4' } }))
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ status: 409, body: { code: 'WORKSPACE_CHANGED', status: 409 } }))

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const dialog = await openDeleteDialog()
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete everything' }))
    expect(await within(dialog).findByRole('alert')).toBeInTheDocument()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')).toHaveLength(1)
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/workspace/delete-all')).toHaveLength(0)
  })

  it('does not retry after the generation changes following preflight and requires a new dialog', async () => {
    let status = { state: 'ready', generation: '4' }
    let gets = 0
    api.on('GET', '/workspace/delete-all', () => {
      gets += 1
      return { body: status }
    })
    api.on('GET', '/confirmations/session', () => ({ body: { csrfToken: 'csrf-1' } }))
    api.on('POST', '/confirmations', () => ({ body: { confirmationToken: 'tok' } }))
    let posts = 0
    api.on('POST', '/workspace/delete-all', () => {
      posts += 1
      if (posts === 1) {
        status = { state: 'ready', generation: '5' }
        return { status: 409, body: { code: 'WORKSPACE_CHANGED', status: 409 } }
      }
      return { status: 202, body: { state: 'pending', generation: '6' } }
    })

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const dialog = await openDeleteDialog()
    fireEvent.change(within(dialog).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    const confirm = within(dialog).getByRole('button', { name: 'Delete everything' })
    fireEvent.click(confirm)

    expect(await within(dialog).findByRole('alert')).toBeInTheDocument()
    await waitFor(() => expect(gets).toBeGreaterThanOrEqual(3))
    await new Promise((resolve) => setTimeout(resolve, 10))
    const getsBeforeRetry = gets
    fireEvent.click(confirm)
    await waitFor(() => expect(gets).toBeGreaterThan(getsBeforeRetry))
    await waitFor(() => expect(within(dialog).queryByRole('status')).toBeNull())
    expect(posts).toBe(1)
    expect(api.requests.filter((r) => r.method === 'POST' && r.path === '/confirmations')).toHaveLength(1)

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    const reopened = await openDeleteDialog()
    fireEvent.change(within(reopened).getByLabelText('Type DELETE to confirm'), { target: { value: 'DELETE' } })
    fireEvent.click(within(reopened).getByRole('button', { name: 'Delete everything' }))
    await waitFor(() => expect(posts).toBe(2))
    const approvals = api.requests
      .filter((r) => r.method === 'POST' && r.path === '/confirmations')
      .map((r) => r.body as { actionId: string; intent: { generation: string } })
    expect(approvals).toHaveLength(2)
    expect(approvals[0].intent.generation).toBe('4')
    expect(approvals[1].intent.generation).toBe('5')
    expect(approvals[0].actionId).not.toBe(approvals[1].actionId)
  })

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
    const dialog = await openDeleteDialog()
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
  it('keeps the confirmation word readable in the pseudo-locale', async () => {
    const catalog = pseudoLocalize(en)
    renderAt(
      <IntlProvider locale="en-XA" messages={catalog}>
        <SettingsPage />
      </IntlProvider>,
      { path: '/settings', routePattern: '/settings' },
    )
    const dialog = await openDeleteDialog(
      catalog['settings.deleteAll.open'],
      catalog['settings.deleteAll.title'],
    )
    const label = dialog.querySelector('label')
    expect(label?.textContent).toContain('DELETE')
    fireEvent.change(within(dialog).getByLabelText(label?.textContent ?? ''), { target: { value: 'DELETE' } })
    expect(within(dialog).getByRole('button', { name: catalog['settings.deleteAll.confirm'] })).toBeEnabled()
  })

  it('explains the scope and limits, keeps confirm disabled until DELETE is typed, and cancel sends nothing', async () => {
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })

    const dialog = await openDeleteDialog()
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
    const dialog = await openDeleteDialog()
    fireEvent(dialog, new Event('cancel', { cancelable: true }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(api.requests.some((r) => r.method === 'POST')).toBe(false)
  })
})

describe('keyboard focus', () => {
  it.each(['Escape', 'Cancel'])('returns to the delete button after %s', async (how) => {
    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const trigger = await readyDeleteTrigger()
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

  it('rejects an empty or truncated ZIP response, saves nothing, and allows a valid retry', async () => {
    const { bytes, localEnds } = makeZip([
      ['manifest.json', '{"formatVersion":1}'],
      ['jobs.json', '[]'],
    ])
    const truncatedAfterEntry = bytes.slice(0, localEnds[0])
    let calls = 0
    api.on('GET', '/workspace/export', () => {
      calls += 1
      const body = calls === 1 ? new Uint8Array(0) : calls === 2 ? truncatedAfterEntry : bytes
      return new Response(body, { status: 200, headers: { 'Content-Type': 'application/zip' } })
    })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    renderAt(<SettingsPage />, { path: '/settings', routePattern: '/settings' })
    const button = screen.getByRole('button', { name: 'Download ZIP' })
    fireEvent.click(button)
    await waitFor(() => expect(api.requests.filter((r) => r.path === '/workspace/export')).toHaveLength(1))
    expect(await screen.findByRole('alert')).toHaveTextContent(/could not be made/i)
    expect(click).not.toHaveBeenCalled()
    expect(URL.createObjectURL).not.toHaveBeenCalled()

    fireEvent.click(button)
    await waitFor(() => expect(api.requests.filter((r) => r.path === '/workspace/export')).toHaveLength(2))
    await waitFor(() => expect(button).not.toHaveAttribute('aria-disabled', 'true'))
    expect(within(document.body).getByRole('alert')).toHaveTextContent(/could not be made/i)
    expect(click).not.toHaveBeenCalled()
    expect(URL.createObjectURL).not.toHaveBeenCalled()

    fireEvent.click(button)
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1))
    expect(click).toHaveBeenCalledTimes(1)
    expect(URL.createObjectURL).toHaveBeenCalledTimes(1)
  })
})
