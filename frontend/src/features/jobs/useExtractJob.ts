import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { invalidateAssessments } from '../matching/assessmentQueries'
import { jobQueryKey } from './useJob'

// One explicit extraction attempt. A retry of the same attempt reuses its action id and token, so the server can replay.
export type ExtractAttempt = { actionId: string; token: string }

// The grant names exactly what is sent: the disclosed provider and model, and the sanitized Job text only.
export function useExtractJob(
  jobId: string,
  disclosure: { provider: string; model: string; disclosureVersion: number },
  attempt: { current: ExtractAttempt | null },
) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      if (!attempt.current) {
        const actionId = crypto.randomUUID()
        const token = await issueConfirmation({
          purpose: 'extract_job',
          resourceId: jobId,
          actionId,
          intent: { ...disclosure, categories: ['sanitized_job_text'] },
        })
        attempt.current = { actionId, token }
      }
      const { actionId, token } = attempt.current
      const { data, error } = await api.POST('/jobs/{id}/extraction', {
        params: { path: { id: jobId } },
        body: { actionId, confirmationToken: token },
      })
      if (error) {
        const code = (error as { code?: string }).code
        if (code === 'CONFIRMATION_REQUIRED' || code === 'ACTION_ID_CONFLICT') {
          attempt.current = null
        }
        throw error
      }
      // Every recorded result, including a replay, is terminal for this action: a later deliberate Send gets a new one.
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
    // The Job and everything derived from it are re-read from the server, never written from the result.
    onSettled: async () => {
      await Promise.all([
        queryClient.cancelQueries({ queryKey: jobQueryKey(jobId) }),
        queryClient.cancelQueries({ queryKey: ['match', jobId] }),
      ])
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: jobQueryKey(jobId) }),
        invalidateAssessments(queryClient),
      ])
    },
  })
}
