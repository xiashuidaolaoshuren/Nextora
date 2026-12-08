import { focusManager } from '@tanstack/react-query'
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { renderAt } from '../../test/renderApp'
import { ProfilePage } from './ProfilePage'

const EMPTY = {
  graduationDates: [],
  languages: [],
  preferredDistricts: [],
  workModes: [],
  preferredEmploymentTypes: [],
  targetRoles: [],
}

function renderProfile() {
  return renderAt(<ProfilePage />, { path: '/profile', routePattern: '/profile' })
}

describe('ProfilePage', () => {
  it('shows every section for an empty profile without a completion gate', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: {
        graduationDates: [],
        languages: [],
        preferredDistricts: [],
        workModes: [],
        preferredEmploymentTypes: [],
        targetRoles: [],
      },
    }))

    renderProfile()

    expect(await screen.findByRole('heading', { name: 'Right to work in Hong Kong' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Languages' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Education and experience' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Preferences' })).toBeInTheDocument()
    expect(screen.queryByText(/complete your profile/i)).toBeNull()
  })

  it('sends only the answered fact for a work-rights answer, and Not sure clears just that fact', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    const residency = await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })
    fireEvent.click(within(residency).getByRole('button', { name: 'Yes' }))
    await waitFor(() => expect(api.requests.some((r) => r.method === 'PATCH')).toBe(true))
    const first = api.requests.find((r) => r.method === 'PATCH')
    expect(first?.body).toEqual({ hongKongPermanentResident: true })

    const canWork = screen.getByRole('group', { name: 'Can you work in Hong Kong now?' })
    fireEvent.click(within(canWork).getByRole('button', { name: 'Not sure' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    const second = api.requests.filter((r) => r.method === 'PATCH')[1]
    expect(second?.body).toEqual({ workPermission: null })
  })

  it('posts the matching statement ID for each situation shortcut', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('POST', '/profile/work-rights-statement', () => ({ body: EMPTY }))

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm a Hong Kong permanent resident\./ }))
    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST')).toBe(true))
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, but I can work/ }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(2))
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, and a new employer/ }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(3))

    expect(api.requests.filter((r) => r.method === 'POST').map((r) => r.body)).toEqual([
      { statementId: 'hk_permanent_resident' },
      { statementId: 'non_resident_with_work_permission' },
      { statementId: 'non_resident_needs_sponsorship' },
    ])
  })

  it('after statement c asks only whether you can work now, and "something else" reveals the three separate questions without posting', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      body: { ...EMPTY, hongKongPermanentResident: false, sponsorshipToStart: true },
    }))

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, and a new employer/ }))

    await waitFor(() =>
      expect(screen.queryByRole('group', { name: 'Are you a Hong Kong permanent resident?' })).toBeNull(),
    )
    const followup = await screen.findByRole('group', { name: 'Can you work in Hong Kong now?' })
    expect(within(followup).queryByRole('button', { pressed: true })).toBeNull()
    expect(screen.queryByRole('group', { name: 'Would a new employer need to apply for a work visa or approval before you can start?' })).toBeNull()

    const postsBefore = api.requests.filter((r) => r.method === 'POST').length
    fireEvent.click(within(group).getByRole('radio', { name: /^Something else, or I'm not sure/ }))
    expect(await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })).toBeInTheDocument()
    expect(screen.getByRole('group', { name: 'Can you work in Hong Kong now?' })).toBeInTheDocument()
    expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(postsBefore)
  })

  it('stores experience as one month count: years and months combined, zero for none, null when blank', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    const years = await screen.findByLabelText('Years of full-time work experience')
    const months = screen.getByLabelText('Months of full-time work experience')

    fireEvent.change(years, { target: { value: '2' } })
    fireEvent.change(months, { target: { value: '3' } })
    fireEvent.blur(months)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({ fullTimeExperienceMonths: 27 })

    fireEvent.click(screen.getByRole('button', { name: 'I have none' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({ fullTimeExperienceMonths: 0 })

    fireEvent.change(years, { target: { value: '' } })
    fireEvent.change(months, { target: { value: '' } })
    fireEvent.blur(months)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(3))
    expect(api.requests.filter((r) => r.method === 'PATCH')[2]?.body).toEqual({ fullTimeExperienceMonths: null })
  })

  it('keeps personal notes in a disclosure marked as unused by checks, saving blank as null', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    const { container } = renderProfile()

    const summary = await screen.findByText('Personal notes')
    expect(summary.closest('details')?.textContent).toContain('not used in checks')
    fireEvent.click(summary)

    const visa = screen.getByLabelText('Visa status')
    fireEvent.change(visa, { target: { value: 'Student visa' } })
    fireEvent.blur(visa)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({ visaStatus: 'Student visa' })

    fireEvent.change(visa, { target: { value: '   ' } })
    fireEvent.blur(visa)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({ visaStatus: null })
    expect(container.querySelector('details')).not.toBeNull()
  })

  it('sends the whole degree list only once a degree is complete, with completed and expected kept apart', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Add degree' }))
    fireEvent.change(screen.getByLabelText('Degree level'), { target: { value: 'master' } })
    fireEvent.change(screen.getByLabelText('Month'), { target: { value: '06' } })
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(0)
    fireEvent.change(screen.getByLabelText('Year'), { target: { value: '2027' } })
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(0)

    const group = screen.getByRole('group', { name: 'Completed or expected' })
    fireEvent.click(within(group).getByRole('button', { name: 'Expected' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({
      graduationDates: [{ degreeLevel: 'master', status: 'expected', year: 2027, month: 6 }],
    })

    fireEvent.click(within(group).getByRole('button', { name: 'Completed' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      graduationDates: [{ degreeLevel: 'master', status: 'completed', year: 2027, month: 6 }],
    })

    fireEvent.click(screen.getByRole('button', { name: 'Remove this degree' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(3))
    expect(api.requests.filter((r) => r.method === 'PATCH')[2]?.body).toEqual({ graduationDates: [] })
  })

  it('records an optional graduation day and clears it back to month precision', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Add degree' }))
    fireEvent.change(screen.getByLabelText('Degree level'), { target: { value: 'master' } })
    fireEvent.change(screen.getByLabelText('Month'), { target: { value: '06' } })
    fireEvent.change(screen.getByLabelText('Year'), { target: { value: '2027' } })
    fireEvent.click(within(screen.getByRole('group', { name: 'Completed or expected' })).getByRole('button', { name: 'Expected' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))

    fireEvent.change(screen.getByLabelText('Day'), { target: { value: '15' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      graduationDates: [{ degreeLevel: 'master', status: 'expected', year: 2027, month: 6, day: 15 }],
    })

    fireEvent.change(screen.getByLabelText('Day'), { target: { value: '' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(3))
    expect(api.requests.filter((r) => r.method === 'PATCH')[2]?.body).toEqual({
      graduationDates: [{ degreeLevel: 'master', status: 'expected', year: 2027, month: 6 }],
    })
  })

  it('shows a saved graduation year the server accepts outside the old range', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: {
        ...EMPTY,
        graduationDates: [{ degreeLevel: 'bachelor', status: 'completed', year: 2100, month: 1 }],
      },
    }))

    renderProfile()

    const year = (await screen.findByLabelText('Year')) as HTMLSelectElement
    expect(year.value).toBe('2100')
    const options = Array.from(year.querySelectorAll('option')).map((option) => option.textContent)
    expect(options).toContain('1900')
    expect(options).toContain('2100')
  })

  it('shows an invalid-date message on the degrees row when the server rejects a graduation date', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'graduationDates[0].month', code: 'INVALID_DATE' }],
      },
    }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Add degree' }))
    fireEvent.change(screen.getByLabelText('Degree level'), { target: { value: 'master' } })
    fireEvent.change(screen.getByLabelText('Month'), { target: { value: '04' } })
    fireEvent.change(screen.getByLabelText('Year'), { target: { value: '2027' } })
    fireEvent.click(within(screen.getByRole('group', { name: 'Completed or expected' })).getByRole('button', { name: 'Expected' }))

    const row = await waitFor(() => {
      const found = document.getElementById('prow-degrees')
      expect(found?.textContent).toContain('That date is not valid.')
      return found
    })
    expect(row).not.toBeNull()
  })

  it('sends the whole languages list with the five-level scale and no "native" option', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    const cantonese = await screen.findByLabelText('Cantonese level')
    const levels = Array.from(cantonese.querySelectorAll('option')).map((o) => o.textContent)
    expect(levels).toEqual(['Not answered', 'None', 'Basic', 'Conversational', 'Proficient', 'Fluent'])

    fireEvent.change(cantonese, { target: { value: 'fluent' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({
      languages: [{ language: 'Cantonese', level: 'fluent' }],
    })

    fireEvent.change(screen.getByLabelText('Other language'), { target: { value: 'Japanese' } })
    fireEvent.change(screen.getByLabelText('Other language level'), { target: { value: 'basic' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      languages: [
        { language: 'Cantonese', level: 'fluent' },
        { language: 'Japanese', level: 'basic' },
      ],
    })
  })

  it('adds an other language only when the Candidate confirms it', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Other language'), { target: { value: 'Japanese' } })
    fireEvent.change(screen.getByLabelText('Other language level'), { target: { value: 'basic' } })
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(0)

    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({
      languages: [{ language: 'Japanese', level: 'basic' }],
    })
  })

  it('sends one add at a time and retries the unchanged draft after a rejection', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    let release: () => void = () => {}
    let calls = 0
    api.on('PATCH', '/profile', async ({ body }) => {
      calls += 1
      if (calls === 1) {
        await new Promise<void>((resolve) => {
          release = resolve
        })
        return {
          status: 400,
          body: {
            type: 'about:blank',
            title: 'Validation failed',
            status: 400,
            code: 'VALIDATION_FAILED',
            errors: [{ field: 'languages[0].language', code: 'DUPLICATE' }],
          },
        }
      }
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Other language'), { target: { value: 'Japanese' } })
    fireEvent.change(screen.getByLabelText('Other language level'), { target: { value: 'basic' } })
    const add = screen.getByRole('button', { name: 'Add language' })
    fireEvent.click(add)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    fireEvent.click(add)
    release()
    expect(await screen.findByText('This entry is already in the list.')).toBeInTheDocument()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1)
    expect((screen.getByLabelText('Other language') as HTMLInputElement).value).toBe('Japanese')

    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      languages: [{ language: 'Japanese', level: 'basic' }],
    })
    await waitFor(() => expect((screen.getByLabelText('Other language') as HTMLInputElement).value).toBe(''))
  })

  it('shows the duplicate-entry message on the languages section when the server rejects a repeat', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'languages[1].language', code: 'DUPLICATE' }],
      },
    }))

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Other language'), { target: { value: 'English' } })
    fireEvent.change(screen.getByLabelText('Other language level'), { target: { value: 'basic' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))

    expect(await screen.findByText('This entry is already in the list.')).toBeInTheDocument()
  })

  it('replaces each preference list wholesale and saves a blank salary floor as null', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    fireEvent.click(within(await screen.findByRole('group', { name: 'Work modes' })).getByRole('button', { name: 'Remote' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({ workModes: ['remote'] })

    fireEvent.click(within(screen.getByRole('group', { name: 'Desired level' })).getByRole('button', { name: 'Mid-level' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({ desiredLevel: 'mid' })

    fireEvent.change(screen.getByLabelText('Add a district'), { target: { value: 'Kwun Tong' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(3))
    expect(api.requests.filter((r) => r.method === 'PATCH')[2]?.body).toEqual({ preferredDistricts: ['Kwun Tong'] })

    const role = screen.getByLabelText('Add a target role')
    fireEvent.change(role, { target: { value: 'Data analyst' } })
    fireEvent.keyDown(role, { key: 'Enter' })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(4))
    expect(api.requests.filter((r) => r.method === 'PATCH')[3]?.body).toEqual({ targetRoles: ['Data analyst'] })

    const salary = screen.getByLabelText('Salary floor in HKD per month')
    fireEvent.change(salary, { target: { value: '22000' } })
    fireEvent.blur(salary)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(5))
    expect(api.requests.filter((r) => r.method === 'PATCH')[4]?.body).toEqual({ salaryFloorHkdMonthly: 22000 })

    fireEvent.change(salary, { target: { value: '' } })
    fireEvent.blur(salary)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(6))
    expect(api.requests.filter((r) => r.method === 'PATCH')[5]?.body).toEqual({ salaryFloorHkdMonthly: null })
  })

  it('shows a too-small message on the salary floor when the server rejects it', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'salaryFloorHkdMonthly', code: 'LESS_THAN_MIN' }],
      },
    }))

    renderProfile()

    const salary = await screen.findByLabelText('Salary floor in HKD per month')
    fireEvent.change(salary, { target: { value: '0' } })
    fireEvent.blur(salary)

    expect(await screen.findByText('This value is too small.')).toBeInTheDocument()
  })

  it('does not show statement c as chosen when saving it fails', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    const c = within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, and a new employer/ })
    fireEvent.click(c)
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'POST')).toHaveLength(1))
    await new Promise((resolve) => setTimeout(resolve, 50))

    expect(c).toHaveAttribute('aria-checked', 'false')
    expect(screen.getByRole('group', { name: 'Are you a Hong Kong permanent resident?' })).toBeInTheDocument()
  })

  it('does not select statement c when saving it fails, so the three questions stay', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, and a new employer/ }))
    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST')).toBe(true))

    await waitFor(() => expect(api.requests.some((r) => r.method === 'POST')).toBe(true))
    expect(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, and a new employer/ })).toHaveAttribute('aria-checked', 'false')
    expect(screen.getByRole('group', { name: 'Are you a Hong Kong permanent resident?' })).toBeInTheDocument()
  })

  it('offers Clear answer only once residency is answered, and clearing sends null for residency alone', async () => {
    const api = installMockApi()
    let stored: Record<string, unknown> = { ...EMPTY, hongKongPermanentResident: true }
    api.on('GET', '/profile', () => ({ body: stored }))
    api.on('PATCH', '/profile', ({ body }) => {
      stored = { ...stored, ...(body as object) }
      return { body: stored }
    })

    renderProfile()

    const residency = await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })
    fireEvent.click(within(residency).getByRole('button', { name: 'Clear answer' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({ hongKongPermanentResident: null })
    await waitFor(() =>
      expect(within(residency).getByRole('button', { name: 'Yes' })).toHaveFocus(),
    )
    expect(within(residency).queryByRole('button', { name: 'Clear answer' })).toBeNull()
  })

  it('keeps a stored unrestricted work permission visible and selected in the follow-up after statement c', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: false, sponsorshipToStart: true, workPermission: 'yes' },
    }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Change' }))
    const followup = await screen.findByRole('group', { name: 'Can you work in Hong Kong now?' })
    expect(within(followup).getByRole('button', { name: 'Yes, without restrictions' })).toHaveAttribute('aria-pressed', 'true')
    expect(within(followup).getAllByRole('button')).toHaveLength(4)
  })

  it('offers no blank choice on a saved degree, so it cannot be left incomplete', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, graduationDates: [{ degreeLevel: 'bachelor', status: 'completed', year: 2024, month: 6 }] },
    }))

    renderProfile()

    const level = await screen.findByLabelText('Degree level')
    expect(level.querySelector('option[value=""]')).toBeNull()
    expect(screen.getByLabelText('Month').querySelector('option[value=""]')).toBeNull()
    expect(screen.getByLabelText('Year').querySelector('option[value=""]')).toBeNull()
  })

  it('keeps a saved day through unrelated degree saves and drops it when the month or year changes', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, graduationDates: [{ degreeLevel: 'bachelor', status: 'completed', year: 2024, month: 6, day: 15 }] },
    }))
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Degree level'), { target: { value: 'master' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual({
      graduationDates: [{ degreeLevel: 'master', status: 'completed', year: 2024, month: 6, day: 15 }],
    })

    fireEvent.change(screen.getByLabelText('Month'), { target: { value: '07' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    const dropped = (api.requests.filter((r) => r.method === 'PATCH')[1]?.body as { graduationDates: Array<{ day?: number | null }> })
      .graduationDates[0]
    expect(dropped?.day ?? null).toBeNull()
  })

  it('queues a second work-mode click behind a save still in flight, so both modes are kept in order', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    let release: () => void = () => {}
    let calls = 0
    api.on('PATCH', '/profile', async ({ body }) => {
      calls += 1
      if (calls === 1) {
        await new Promise<void>((resolve) => {
          release = resolve
        })
      }
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()

    const modes = await screen.findByRole('group', { name: 'Work modes' })
    fireEvent.click(within(modes).getByRole('button', { name: 'Remote' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))

    fireEvent.click(within(modes).getByRole('button', { name: 'Hybrid' }))
    await new Promise((resolve) => setTimeout(resolve, 100))
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1)

    release()
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({ workModes: ['remote', 'hybrid'] })
  })

  it.each([
    {
      name: 'employment types',
      run: async () => {
        const modes = await screen.findByRole('group', { name: 'Employment types' })
        fireEvent.click(within(modes).getByRole('button', { name: 'Full-time' }))
        return () => fireEvent.click(within(modes).getByRole('button', { name: 'Part-time' }))
      },
      first: { preferredEmploymentTypes: ['full_time'] },
      second: { preferredEmploymentTypes: ['full_time', 'part_time'] },
    },
    {
      name: 'districts',
      run: async () => {
        fireEvent.change(await screen.findByLabelText('Add a district'), { target: { value: 'Kwun Tong' } })
        return () => fireEvent.change(screen.getByLabelText('Add a district'), { target: { value: 'Central' } })
      },
      first: { preferredDistricts: ['Kwun Tong'] },
      second: { preferredDistricts: ['Kwun Tong', 'Central'] },
    },
    {
      name: 'target roles',
      run: async () => {
        const role = await screen.findByLabelText('Add a target role')
        fireEvent.change(role, { target: { value: 'Data analyst' } })
        fireEvent.keyDown(role, { key: 'Enter' })
        return () => {
          fireEvent.change(screen.getByLabelText('Add a target role'), { target: { value: 'Analyst' } })
          fireEvent.keyDown(screen.getByLabelText('Add a target role'), { key: 'Enter' })
        }
      },
      first: { targetRoles: ['Data analyst'] },
      second: { targetRoles: ['Data analyst', 'Analyst'] },
    },
  ])('queues a second $name change behind a save in flight, so both are kept', async ({ run, first, second }) => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    let release: () => void = () => {}
    let calls = 0
    api.on('PATCH', '/profile', async ({ body }) => {
      calls += 1
      if (calls === 1) {
        await new Promise<void>((resolve) => {
          release = resolve
        })
      }
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()
    const second_ = await run()
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    expect(api.requests.filter((r) => r.method === 'PATCH')[0]?.body).toEqual(first)

    second_()
    await new Promise((resolve) => setTimeout(resolve, 100))
    expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1)

    release()
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual(second)
  })

  it('ignores a background refresh that was already in flight when a save started', async () => {
    const api = installMockApi()
    let gets = 0
    let releaseStaleGet: () => void = () => {}
    api.on('GET', '/profile', async () => {
      gets += 1
      if (gets === 2) {
        await new Promise<void>((resolve) => {
          releaseStaleGet = resolve
        })
      }
      return { body: EMPTY }
    })
    api.on('PATCH', '/profile', ({ body }) => ({ body: { ...EMPTY, ...(body as object) } }))

    renderProfile()

    const modes = await screen.findByRole('group', { name: 'Work modes' })
    // Returning to the window refetches stale queries. That starts the background refresh held above.
    focusManager.setFocused(false)
    focusManager.setFocused(true)
    await waitFor(() => expect(gets).toBe(2))

    fireEvent.click(within(modes).getByRole('button', { name: 'Remote' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    await waitFor(() => expect(typeof releaseStaleGet).toBe('function'))
    releaseStaleGet()
    await new Promise((resolve) => setTimeout(resolve, 100))

    fireEvent.click(within(modes).getByRole('button', { name: 'Hybrid' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({ workModes: ['remote', 'hybrid'] })
  })

  it('does not keep a rejected language: the next save leaves it out, and the typed name stays for a retry', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    let rejectNext = true
    api.on('PATCH', '/profile', ({ body }) => {
      if (rejectNext) {
        rejectNext = false
        return {
          status: 400,
          body: {
            type: 'about:blank',
            title: 'Validation failed',
            status: 400,
            code: 'VALIDATION_FAILED',
            errors: [{ field: 'languages[0].language', code: 'DUPLICATE' }],
          },
        }
      }
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Other language'), { target: { value: 'Japanese' } })
    fireEvent.change(screen.getByLabelText('Other language level'), { target: { value: 'basic' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add language' }))
    expect(await screen.findByText('This entry is already in the list.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Remove Japanese' })).toBeNull()
    expect((screen.getByLabelText('Other language') as HTMLInputElement).value).toBe('Japanese')

    fireEvent.change(screen.getByLabelText('English level'), { target: { value: 'fluent' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      languages: [{ language: 'English', level: 'fluent' }],
    })
  })

  it('guard: two quick language choices are both kept in order', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', async ({ body }) => {
      await new Promise((resolve) => setTimeout(resolve, 30))
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()

    fireEvent.change(await screen.findByLabelText('Cantonese level'), { target: { value: 'fluent' } })
    fireEvent.change(screen.getByLabelText('English level'), { target: { value: 'basic' } })
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    await new Promise((resolve) => setTimeout(resolve, 200))
    expect(api.requests.filter((r) => r.method === 'PATCH')[1]?.body).toEqual({
      languages: [
        { language: 'Cantonese', level: 'fluent' },
        { language: 'English', level: 'basic' },
      ],
    })
  })

  it('shows the rejection under the residency question when its save fails', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'hongKongPermanentResident', code: 'UNSUPPORTED_VALUE' }],
      },
    }))

    renderProfile()

    const residency = await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })
    fireEvent.click(within(residency).getByRole('button', { name: 'Yes' }))

    await waitFor(() => {
      expect(document.getElementById('pq-residency')?.textContent).toContain('Choose one of the listed options.')
    })
    expect(within(residency).getByRole('button', { name: 'Yes' })).toHaveAttribute('aria-pressed', 'false')
  })

  it('shows a message by the situation list when a situation statement fails to save', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm a Hong Kong permanent resident\./ }))

    await waitFor(() => {
      expect(group.parentElement?.textContent).toContain('Something went wrong. Try again.')
    })
  })

  it.each([
    ['13.5 years', { years: '13.5', months: '' }],
    ['12 months', { years: '', months: '12' }],
    ['61 years', { years: '61', months: '' }],
  ])('does not save experience of %s, and says the allowed range instead', async (_label, { years, months }) => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({ body: EMPTY }))

    renderProfile()

    const yearsInput = await screen.findByLabelText('Years of full-time work experience')
    const monthsInput = screen.getByLabelText('Months of full-time work experience')
    fireEvent.change(yearsInput, { target: { value: years } })
    fireEvent.change(monthsInput, { target: { value: months } })
    fireEvent.blur(monthsInput)

    expect(await screen.findByText('Enter whole years from 0 to 60 and months from 0 to 11.')).toBeInTheDocument()
    expect(api.requests.some((r) => r.method === 'PATCH')).toBe(false)
  })

  it('shows a failed experience save on the experience row', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    const yearsInput = await screen.findByLabelText('Years of full-time work experience')
    fireEvent.change(yearsInput, { target: { value: '5' } })
    fireEvent.blur(yearsInput)

    await waitFor(() => {
      expect(document.getElementById('prow-exp')?.textContent).toContain('Something went wrong. Try again.')
    })
  })

  it('shows a failed note save on that note row, and a later successful save clears it', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    let saves = 0
    api.on('PATCH', '/profile', ({ body }) => {
      saves += 1
      if (saves === 1) {
        return { status: 500, body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' } }
      }
      return { body: { ...EMPTY, ...(body as object) } }
    })

    renderProfile()

    fireEvent.click(await screen.findByText('Personal notes'))
    const visa = screen.getByLabelText('Visa status')
    const row = visa.closest('.p-row') as HTMLElement
    fireEvent.change(visa, { target: { value: 'Student visa' } })
    fireEvent.blur(visa)

    await waitFor(() => expect(row.textContent).toContain('Something went wrong. Try again.'))

    fireEvent.change(visa, { target: { value: 'Student visa, renewed' } })
    fireEvent.blur(visa)

    await waitFor(() => expect(row.textContent).not.toContain('Something went wrong. Try again.'))
  })

  it('shows a too-small salary message on the salary row, not at the foot of the section', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 400,
      body: {
        type: 'about:blank',
        title: 'Validation failed',
        status: 400,
        code: 'VALIDATION_FAILED',
        errors: [{ field: 'salaryFloorHkdMonthly', code: 'LESS_THAN_MIN' }],
      },
    }))

    renderProfile()

    const salary = await screen.findByLabelText('Salary floor in HKD per month')
    fireEvent.change(salary, { target: { value: '-5' } })
    fireEvent.blur(salary)

    await waitFor(() => {
      expect(document.getElementById('prow-salary')?.textContent).toContain('This value is too small.')
    })
  })

  it('shows a failed work-mode save on the work-modes row', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))
    api.on('PATCH', '/profile', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    const modes = await screen.findByRole('group', { name: 'Work modes' })
    fireEvent.click(within(modes).getByRole('button', { name: 'Remote' }))

    await waitFor(() => {
      expect(document.getElementById('prow-workModes')?.textContent).toContain('Something went wrong. Try again.')
    })
  })

  it('shows a saved situation a as a summary with a Change button instead of the choices', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: true, workPermission: 'yes', sponsorshipToStart: false },
    }))

    renderProfile()

    expect(await screen.findByText('Saved')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Change' })).toBeInTheDocument()
    expect(screen.queryByRole('radiogroup', { name: 'Which describes you?' })).toBeNull()
  })

  it('opens the choices with the saved situation checked when Change is pressed', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: true, workPermission: 'yes', sponsorshipToStart: false },
    }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Change' }))

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    expect(within(group).getByRole('radio', { name: /^I'm a Hong Kong permanent resident\./ })).toHaveAttribute('aria-checked', 'true')
    expect(screen.queryByRole('button', { name: 'Change' })).toBeNull()
  })

  it('returns to the summary once a changed situation of a or b is saved', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: true, workPermission: 'yes', sponsorshipToStart: false },
    }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      body: { ...EMPTY, hongKongPermanentResident: false, workPermission: 'yes', sponsorshipToStart: false },
    }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Change' }))
    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, but I can work/ }))

    expect(await screen.findByText('Saved')).toBeInTheDocument()
  })

  it('stays open with the error when a changed situation fails to save', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: true, workPermission: 'yes', sponsorshipToStart: false },
    }))
    api.on('POST', '/profile/work-rights-statement', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Change' }))
    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^I'm not a Hong Kong permanent resident, but I can work/ }))

    await waitFor(() => expect(group.parentElement?.textContent).toContain('Something went wrong. Try again.'))
    expect(screen.queryByText('Saved')).toBeNull()
  })

  it('keeps the three questions open when their answers add up to a or b', async () => {
    const api = installMockApi()
    let saved: Record<string, unknown> = { ...EMPTY }
    api.on('GET', '/profile', () => ({ body: saved }))
    api.on('PATCH', '/profile', ({ body }) => {
      saved = { ...saved, ...(body as object) }
      return { body: saved }
    })

    renderProfile()

    const group = await screen.findByRole('radiogroup', { name: 'Which describes you?' })
    fireEvent.click(within(group).getByRole('radio', { name: /^Something else, or I'm not sure/ }))

    const residency = await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })
    fireEvent.click(within(residency).getByRole('button', { name: 'No' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1))
    fireEvent.click(within(screen.getByRole('group', { name: 'Can you work in Hong Kong now?' })).getByRole('button', { name: 'Yes, without restrictions' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(2))
    fireEvent.click(within(screen.getByRole('group', { name: 'Would a new employer need to apply for a work visa or approval before you can start?' })).getByRole('button', { name: 'No, I can start without it' }))
    await waitFor(() => expect(api.requests.filter((r) => r.method === 'PATCH')).toHaveLength(3))
    await new Promise((resolve) => setTimeout(resolve, 50))

    expect(screen.getByRole('group', { name: 'Are you a Hong Kong permanent resident?' })).toBeInTheDocument()
    expect(screen.getByRole('group', { name: 'Can you work in Hong Kong now?' })).toBeInTheDocument()
    expect(screen.queryByText('Saved')).toBeNull()
  })

  it('explains under an unanswered work-rights question that it shows as Unknown, and drops that line once answered', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      body: { ...EMPTY, hongKongPermanentResident: true },
    }))

    renderProfile()

    await screen.findByRole('group', { name: 'Are you a Hong Kong permanent resident?' })
    const unanswered = document.getElementById('pq-canWork')
    expect(unanswered?.textContent).toContain('Until you answer, checks that need this show as Unknown, never as No.')
    expect(document.getElementById('pq-residency')?.textContent).not.toContain('Until you answer')
  })

  it('shows degree months by name while keeping their two-digit values', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({ body: EMPTY }))

    renderProfile()

    fireEvent.click(await screen.findByRole('button', { name: 'Add degree' }))
    const month = screen.getByLabelText('Month')
    const march = within(month).getByRole('option', { name: 'March' })
    expect((march as HTMLOptionElement).value).toBe('03')
  })

  it('shows a loading message while the profile is being fetched', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => new Promise(() => {}))

    renderProfile()

    expect(await screen.findByText('Loading your profile.')).toBeInTheDocument()
  })

  it('shows a cataloged error notice when the profile cannot be loaded', async () => {
    const api = installMockApi()
    api.on('GET', '/profile', () => ({
      status: 500,
      body: { type: 'about:blank', title: 'Error', status: 500, code: 'INTERNAL' },
    }))

    renderProfile()

    expect(await screen.findByRole('alert')).toHaveTextContent(/./)
    expect(screen.queryByRole('heading', { name: 'Languages' })).toBeNull()
  })
})
