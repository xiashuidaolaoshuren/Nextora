import { ESLint } from 'eslint'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const here = path.dirname(fileURLToPath(import.meta.url))
const root = path.resolve(here, '..')
const lintFixtures = path.join(here, '__fixtures__', 'lint')

async function literalStringErrors(fixture) {
  const eslint = new ESLint({ cwd: root, ignore: false })
  const results = await eslint.lintFiles([path.join(lintFixtures, fixture)])
  return results
    .flatMap((result) => result.messages)
    .filter((message) => message.ruleId === 'formatjs/no-literal-string-in-jsx')
}

describe('formatjs lint guard', () => {
  it('accepts catalog calls in visible text and accessible attributes', async () => {
    expect(await literalStringErrors('ok.tsx')).toEqual([])
  })

  for (const fixture of [
    'literal-child.tsx',
    'literal-expr.tsx',
    'literal-aria.tsx',
    'literal-placeholder.tsx',
    'custom-prop.tsx',
  ]) {
    it(`reports uncataloged strings in ${fixture}`, async () => {
      expect((await literalStringErrors(fixture)).length).toBeGreaterThanOrEqual(1)
    })
  }
})
