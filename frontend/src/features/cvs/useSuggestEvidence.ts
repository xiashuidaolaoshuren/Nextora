import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { EVIDENCE_QUERY_KEY } from '../evidence/useEvidence'

// One explicit suggestion attempt. A retry of the same attempt reuses its action id and token, so the server can replay.
export type SuggestAttempt = { actionId: string; token: string }

// The grant names exactly what is sent: the Anthropic provider, the workspace's model, and extracted CV text only.
export function useSuggestEvidence(
  cvVersionId: string,
  model: string,
  attempt: { current: SuggestAttempt | null },
) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      if (!attempt.current) {
        const actionId = crypto.randomUUID()
        const token = await issueConfirmation({
          purpose: 'suggest_evidence',
          resourceId: cvVersionId,
          actionId,
          intent: { provider: 'Anthropic', model, disclosureVersion: 1, categories: ['extracted_cv_text'] },
        })
        attempt.current = { actionId, token }
      }
      const { actionId, token } = attempt.current
      const { data, error } = await api.POST('/cv-versions/{id}/evidence-suggestions', {
        params: { path: { id: cvVersionId } },
        body: { actionId, confirmationToken: token },
      })
      if (error) {
        const code = (error as { code?: string }).code
        if (code === 'CONFIRMATION_REQUIRED' || code === 'ACTION_ID_CONFLICT') {
          attempt.current = null
        }
        throw error
      }
      return data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: EVIDENCE_QUERY_KEY }),
  })
}
