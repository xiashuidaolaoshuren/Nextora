import { describe, expect, it } from 'vitest'
import en from './catalogs/en.json'

// The active provider is configured on the server and reported by /workspace. A catalog message that names one would
// tell the Candidate their text goes somewhere it may not go, so provider names reach the screen only as arguments.
const PROVIDER_NAMES = /anthropic|claude|deepseek|openai|gemini/i

describe('catalog provider neutrality', () => {
  it('names no model provider in any message', () => {
    const offenders = Object.entries(en)
      .filter(([, message]) => PROVIDER_NAMES.test(message))
      .map(([id]) => id)
    expect(offenders).toEqual([])
  })
})
