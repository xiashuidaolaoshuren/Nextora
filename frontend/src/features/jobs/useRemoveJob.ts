import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { jobQueryKey } from './useJob'
import { JOBS_QUERY_KEY } from './useJobs'

// Confirmed removal: the browser session issues a short-lived token bound to this Job and a fresh action id,
// then the same action id and token are sent with the delete. Nothing is sent until the Candidate confirms.
export function useRemoveJob(jobId: string) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  return useMutation({
    mutationFn: async () => {
      const actionId = crypto.randomUUID()
      const confirmationToken = await issueConfirmation({
        purpose: 'job_remove',
        resourceId: jobId,
        actionId,
        intent: {},
      })
      const removed = await api.DELETE('/jobs/{id}', {
        params: {
          path: { id: jobId },
          header: {
            'X-Action-Id': actionId,
            'X-Confirmation-Token': confirmationToken,
          },
        },
      })
      if (removed.error) {
        throw removed.error
      }
      return actionId
    },
    onSuccess: async () => {
      queryClient.removeQueries({ queryKey: jobQueryKey(jobId) })
      await queryClient.invalidateQueries({ queryKey: JOBS_QUERY_KEY })
      navigate('/jobs')
    },
  })
}
