import { readFileSync } from 'node:fs'
import path from 'node:path'
import { screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import en from './catalogs/en.json'
import { PageHead } from '../ui/PageHead'
import { renderWithIntl } from '../test/renderWithIntl'
import { render } from '@testing-library/react'
import { App } from '../app/App'
import { installMockApi, type MockApi } from '../test/mockApi'

let api: MockApi

const shellCss = readFileSync(path.resolve(process.cwd(), 'src/styles/shell.css'), 'utf8')
const jobsCss = readFileSync(path.resolve(process.cwd(), 'src/styles/jobs.css'), 'utf8')

function ruleBody(css: string, selector: string): string {
  const ruleStart = css.indexOf(`${selector} {`)
  if (ruleStart < 0) {
    throw new Error(`missing rule ${selector}`)
  }
  const bodyStart = css.indexOf('{', ruleStart) + 1
  return css.slice(bodyStart, css.indexOf('}', bodyStart))
}

describe('long, pseudo and CJK text', () => {
  for (const selector of ['.page-title', '.page-desc', '.nav-item', '.sidebar-foot']) {
    it(`lets ${selector} wrap instead of truncating`, () => {
      const body = ruleBody(shellCss, selector)
      expect(body).not.toMatch(/white-space:\s*nowrap/)
      expect(body).not.toMatch(/(?:^|[^-])width:\s*[0-9.]+px/)
    })
  }

  it('sizes the sidebar row to its content on phones, leaving no empty band', () => {
    const phone = shellCss.slice(shellCss.indexOf('@media (max-width: 900px)'))
    const appRule = ruleBody(phone, '.app')
    expect(appRule).toMatch(/grid-template-rows:\s*auto\s+1fr/)
  })

  it('keeps a readable value column when the Job fields card is narrow', () => {
    expect(ruleBody(jobsCss, '.field-list')).toMatch(/container-type:\s*inline-size/)
    expect(ruleBody(jobsCss, '.field-row')).toMatch(
      /grid-template-columns:\s*160px\s+minmax\(180px,\s*1fr\)\s+minmax\(0,\s*auto\)/,
    )
    expect(ruleBody(jobsCss, '.field-row .f-meta')).toMatch(/max-width:\s*240px/)
    const narrowStart = jobsCss.indexOf('@container (max-width: 680px)')
    expect(narrowStart).toBeGreaterThan(-1)
    const narrow = jobsCss.slice(narrowStart, narrowStart + 400)
    expect(narrow).toMatch(/grid-template-columns:\s*minmax\(110px,\s*148px\)\s+minmax\(0,\s*1fr\)/)
    expect(narrow).toMatch(/\.field-row \.f-meta\s*\{[^}]*grid-column:\s*2/)
  })

  it('renders the shell in the pseudo locale without truncation helpers', async () => {
    window.history.pushState({}, '', '/?locale=en-XA')
    render(<App />)
    await screen.findByRole('heading', { level: 1 })
    expect(screen.queryByText(en['shell.nav.jobs'])).toBeNull()
    const links = screen.getAllByRole('link')
    expect(links.some((link) => link.textContent?.includes('['))).toBe(true)
    expect(document.querySelectorAll('.od-truncate')).toHaveLength(0)
  })

  it('renders a long CJK title in full', () => {
    const cjkTitle = '職位與申請：你正在考慮的每一份工作，以及需要注意的事項'
    renderWithIntl(<PageHead titleId="jobs.title" descriptionId="jobs.description" />, {
      catalog: { ...en, 'jobs.title': cjkTitle },
    })
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(cjkTitle)
  })
})

beforeEach(() => {
  window.localStorage.clear()
  api = installMockApi()
  api.on('GET', '/workspace', () => ({
    body: { storage: 'local', model: { available: false }, disclosureVersion: 1 },
  }))
  api.on('GET', '/workspace/delete-all', () => ({ body: { state: 'ready', generation: '0' } }))
  api.on('GET', '/jobs', () => ({ body: [] }))
})

afterEach(() => {
  vi.unstubAllGlobals()
})
