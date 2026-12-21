import { describe, expect, it } from 'vitest'
import { matchRefetchInterval } from './useMatch'

describe('matchRefetchInterval', () => {
  it('polls the read only while the server reports a refresh is running', () => {
    expect(matchRefetchInterval({ fit: { refreshing: true } })).toEqual(expect.any(Number))
    expect(matchRefetchInterval({ fit: { refreshing: false } })).toBe(false)
  })

  it('does not poll before any result has loaded', () => {
    expect(matchRefetchInterval(undefined)).toBe(false)
  })
})
