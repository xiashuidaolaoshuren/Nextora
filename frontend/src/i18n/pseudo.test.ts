import { parse } from '@formatjs/icu-messageformat-parser'
import { describe, expect, it } from 'vitest'
import en from './catalogs/en.json'
import { pseudoLocalize } from './pseudo'

describe('pseudoLocalize', () => {
  it('keeps placeholders, plural structure and the pound sign valid', () => {
    const source = {
      'a.count': '{count, plural, one {# job} other {# jobs}}',
      'a.hello': 'Hello {name}',
    }
    const pseudo = pseudoLocalize(source)
    expect(pseudo['a.count']).toContain('count, plural')
    expect(pseudo['a.count']).toContain('#')
    expect(pseudo['a.hello']).toContain('{name}')
    expect(pseudo['a.count'].length).toBeGreaterThan(source['a.count'].length)
    expect(() => parse(pseudo['a.count'])).not.toThrow()
    expect(() => parse(pseudo['a.hello'])).not.toThrow()
  })

  it('lengthens every catalog message and keeps it parseable', () => {
    const pseudo = pseudoLocalize(en)
    for (const [id, message] of Object.entries(en)) {
      expect(pseudo[id].length, id).toBeGreaterThan(message.length)
      expect(() => parse(pseudo[id]), id).not.toThrow()
    }
  })

  it('accents and brackets literal text', () => {
    const value = pseudoLocalize({ 'a.hello': 'Hello' })['a.hello']
    expect(value).toMatch(/^\[/)
    expect(value).toMatch(/\]$/)
    expect(value).toMatch(/[éó]/)
  })
})
