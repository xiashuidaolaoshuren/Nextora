import { api } from '../../api/client'

type ConfirmationIntent = { toStatus?: string; note?: string | null }

export type IssueConfirmationInput =
  | { purpose: 'job_remove'; resourceId: string; actionId: string; intent: Record<string, never> }
  | { purpose: 'cv_delete'; resourceId: string; actionId: string; intent: Record<string, never> }
  | {
      purpose: 'application_applied'
      resourceId: string
      actionId: string
      expectedRevision: number
      intent: ConfirmationIntent
    }

// Browser-session approval: fetch the same-origin CSRF token, then ask the backend for a short-lived token
// bound to this exact purpose, resource, action and intent. Nothing is issued before the Candidate confirms.
// Throws the Problem body on failure.
export async function issueConfirmation(input: IssueConfirmationInput): Promise<string> {
  const session = await api.GET('/confirmations/session', {
    params: { header: { 'X-Nextora-Interaction': 'browser' } },
  })
  if (session.error || !session.data) {
    throw session.error
  }
  const confirmation = await api.POST('/confirmations', {
    params: { header: { 'X-CSRF-Token': session.data.csrfToken } },
    body: input,
  })
  if (confirmation.error || !confirmation.data) {
    throw confirmation.error
  }
  return confirmation.data.confirmationToken
}
