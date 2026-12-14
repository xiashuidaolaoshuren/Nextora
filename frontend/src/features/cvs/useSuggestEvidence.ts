import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { EVIDENCE_QUERY_KEY } from '../evidence/useEvidence'

// One explicit suggestion attempt. A retry of the same attempt reuses its action id and token, so the server can replay.
export type SuggestAttempt = { actionId: string; token: string }

// The grant names exactly what is sent: the provider and disclosure the workspace reported, and extracted CV text only.
export function useSuggestEvidence(
  cvVersionId: string,
  disclosure: { provider: string; model: string; disclosureVersion: number },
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
          intent: { ...disclosure, categories: ['extracted_cv_text'] },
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
      // A recorded failure or interruption is terminal for this action: a deliberate retry gets a new one.
      if (data?.disposition === 'failed' || data?.disposition === 'interrupted') {
        attempt.current = null
      }
      return data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: EVIDENCE_QUERY_KEY }),
  })
}
