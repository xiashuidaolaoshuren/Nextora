import { describe, expect, it } from 'vitest'
import { problemMessageId } from './problem'

describe('problemMessageId', () => {
  it('maps a known code to its catalog message', () => {
    expect(problemMessageId({ code: 'NOT_FOUND' })).toBe('errors.code.NOT_FOUND')
  })

  it('maps an unknown or missing code to the generic message', () => {
    expect(problemMessageId({ code: 'SOMETHING_NEW' })).toBe('errors.unknown')
    expect(problemMessageId(null)).toBe('errors.unknown')
  })

  it('is case sensitive so a lower-case code is not mistaken for a known one', () => {
    expect(problemMessageId({ code: 'not_found' })).toBe('errors.unknown')
  })
})
