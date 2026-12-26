import { api } from '../../api/client'

type ConfirmationIntent = { toStatus?: string; note?: string | null }

// The provider and version come from the workspace's disclosure; the backend accepts only what it is configured with.
type ProviderDisclosure = {
  provider: string
  model: string
  disclosureVersion: number
}

export type IssueConfirmationInput =
  | { purpose: 'workspace_delete_all'; actionId: string; intent: { generation: string } }
  | { purpose: 'job_remove'; resourceId: string; actionId: string; intent: Record<string, never> }
  | { purpose: 'cv_delete'; resourceId: string; actionId: string; intent: Record<string, never> }
  | {
      purpose: 'application_applied'
      resourceId: string
      actionId: string
      expectedRevision: number
      intent: ConfirmationIntent
    }
  | {
      purpose: 'extract_job'
      resourceId: string
      actionId: string
      intent: ProviderDisclosure & { categories: ['sanitized_job_text'] }
    }
  | {
      purpose: 'suggest_evidence'
      resourceId: string
      actionId: string
      intent: ProviderDisclosure & { categories: ['extracted_cv_text'] }
    }
  | {
      purpose: 'map_requirements'
      resourceId: string
      actionId: string
      intent: ProviderDisclosure & { categories: ['job_requirements', 'confirmed_evidence'] }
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
