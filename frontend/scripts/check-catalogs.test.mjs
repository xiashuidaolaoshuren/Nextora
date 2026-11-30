import { spawnSync } from 'node:child_process'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const here = path.dirname(fileURLToPath(import.meta.url))
const script = path.join(here, 'check-catalogs.mjs')
const fixtures = path.join(here, '__fixtures__', 'catalogs')

function run(fixture, extraArgs = []) {
  const result = spawnSync(
    process.execPath,
    [
      script,
      '--catalogs',
      path.join(fixtures, fixture, 'catalogs'),
      '--source',
      path.join(fixtures, fixture, 'src'),
      ...extraArgs,
    ],
    { encoding: 'utf8' },
  )
  return { status: result.status, output: `${result.stdout}${result.stderr}` }
}

describe('check-catalogs', () => {
  it('accepts matching catalogs', () => {
    expect(run('ok').status).toBe(0)
  })

  it('reports a key missing from another locale', () => {
    const { status, output } = run('missing-key')
    expect(status).toBe(1)
    expect(output).toContain('shell.greeting')
  })

  it('reports a key that is not in the source catalog', () => {
    const { status, output } = run('extra-key')
    expect(status).toBe(1)
    expect(output).toContain('shell.obsolete')
  })

  it('reports invalid ICU with the message id', () => {
    const { status, output } = run('bad-icu')
    expect(status).toBe(1)
    expect(output).toContain('shell.count')
  })

  it('reports placeholder names and argument types that differ from the source catalog', () => {
    const { status, output } = run('placeholder-mismatch')
    expect(status).toBe(1)
    expect(output).toContain('shell.greeting')
    expect(output).toContain('shell.count')
  })

  it('reports ids that do not follow the catalog id format', () => {
    const { status, output } = run('bad-id')
    expect(status).toBe(1)
    expect(output).toContain('Shell.Brand')
  })

  it('reports empty messages', () => {
    const { status, output } = run('empty')
    expect(status).toBe(1)
    expect(output).toContain('shell.brand')
  })

  it('reports source-catalog ids that no source file references', () => {
    const { status, output } = run('unused')
    expect(status).toBe(1)
    expect(output).toContain('shell.unused')
  })
})
