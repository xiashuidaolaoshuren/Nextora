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

  it('accepts only the disclosed provider categories', () => {
    const extraction: IssueConfirmationInput = {
      purpose: 'extract_job',
      resourceId: 'job-1',
      actionId: '00000000-0000-4000-8000-000000000011',
      intent: {
        provider: 'Anthropic',
        model: 'claude-opus-5-5',
        disclosureVersion: 1,
        categories: ['sanitized_job_text'],
      },
    }
    const suggestions: IssueConfirmationInput = {
      purpose: 'suggest_evidence',
      resourceId: 'cv-1',
      actionId: '00000000-0000-4000-8000-000000000012',
      intent: {
        provider: 'Anthropic',
        model: 'claude-opus-5-5',
        disclosureVersion: 1,
        categories: ['extracted_cv_text'],
      },
    }
    const fit: IssueConfirmationInput = {
      purpose: 'map_requirements',
      resourceId: 'job-1',
      actionId: '00000000-0000-4000-8000-000000000013',
      intent: {
        provider: 'Anthropic',
        model: 'claude-opus-5-5',
        disclosureVersion: 1,
        categories: ['job_requirements', 'confirmed_evidence'],
      },
    }
    expect([extraction.purpose, suggestions.purpose, fit.purpose]).toEqual([
      'extract_job',
      'suggest_evidence',
      'map_requirements',
    ])

    const mismatched: IssueConfirmationInput = {
      purpose: 'extract_job',
      resourceId: 'job-1',
      actionId: '00000000-0000-4000-8000-000000000014',
      intent: {
        provider: 'Anthropic',
        model: 'claude-opus-5-5',
        disclosureVersion: 1,
        // @ts-expect-error profile is not disclosed for job extraction
        categories: ['profile'],
      },
    }
    expect(mismatched.purpose).toBe('extract_job')
  })
})
