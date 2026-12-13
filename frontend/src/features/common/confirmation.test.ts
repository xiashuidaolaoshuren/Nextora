import { describe, expect, it } from 'vitest'
import { type IssueConfirmationInput } from './confirmation'

describe('IssueConfirmationInput', () => {
  it('accepts a cv_delete confirmation with empty intent and no expectedRevision', () => {
    const input: IssueConfirmationInput = {
      purpose: 'cv_delete',
      resourceId: 'cv-1',
      actionId: '00000000-0000-4000-8000-000000000001',
      intent: {},
    }
    expect(input.purpose).toBe('cv_delete')
  })
})
