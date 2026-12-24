import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { invalidateAssessments } from './assessmentQueries'

// One explicit refresh attempt. A retry after an error with no recorded result reuses its action and grant,
// so the server can replay it instead of calling the provider again.
export type RefreshAttempt = { actionId: string; token: string }

// The grant names exactly what is sent: the disclosed provider and model, and the Job requirements and confirmed evidence.
export function useRefreshFit(
  jobId: string,
  disclosure: { provider: string; model: string; disclosureVersion: number },
  attempt: { current: RefreshAttempt | null },
) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      if (!attempt.current) {
        const actionId = crypto.randomUUID()
        const token = await issueConfirmation({
          purpose: 'map_requirements',
          resourceId: jobId,
          actionId,
          intent: { ...disclosure, categories: ['job_requirements', 'confirmed_evidence'] },
        })
        attempt.current = { actionId, token }
      }
      const { actionId, token } = attempt.current
      const { data, error } = await api.POST('/jobs/{id}/match/evidence-fit', {
        params: { path: { id: jobId } },
        body: { actionId, confirmationToken: token },
      })
      if (error) {
        const code = (error as { code?: string }).code
        // Conflicts mean the server has already discarded this action, so a retry must start a new one.
        if (
          code === 'CONFIRMATION_REQUIRED' ||
          code === 'ACTION_ID_CONFLICT' ||
          code === 'FIT_INPUTS_CHANGED' ||
          code === 'FIT_SUPERSEDED'
        ) {
          attempt.current = null
        }
        throw error
      }
      // Every recorded result, including a replay, is final for this action: the next deliberate refresh gets a new one.
      if (
        data?.replayed ||
        data?.disposition === 'completed' ||
        data?.disposition === 'discarded' ||
        data?.disposition === 'failed' ||
        data?.disposition === 'interrupted'
      ) {
        attempt.current = null
      }
      return data
    },
    // The view is re-read from the server. A response's fit is never written into the cache.
    onSettled: () => invalidateAssessments(queryClient),
  })
}
