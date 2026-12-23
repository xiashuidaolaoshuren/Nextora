import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import { WORKSPACE_DELETION_QUERY_KEY } from './useWorkspaceDeletion'

// Reads the live generation, approves exactly that generation, then posts once with the same action and token.
// A refusal refetches status and never resubmits; the next click starts a new approval with a new action id.
export function useDeleteWorkspace() {
  const queryClient = useQueryClient()
  return useMutation({
    onError: () => queryClient.invalidateQueries({ queryKey: WORKSPACE_DELETION_QUERY_KEY }),
    // Acceptance is the server's word: drop any older in-flight status and show pending from the 202 body.
    onSuccess: async (accepted) => {
      await queryClient.cancelQueries({ queryKey: WORKSPACE_DELETION_QUERY_KEY })
      queryClient.setQueryData(WORKSPACE_DELETION_QUERY_KEY, accepted)
    },
    mutationFn: async () => {
      const status = await api.GET('/workspace/delete-all')
      if (status.error || !status.data) {
        throw status.error
      }
      const actionId = crypto.randomUUID()
      const confirmationToken = await issueConfirmation({
        purpose: 'workspace_delete_all',
        actionId,
        intent: { generation: status.data.generation },
      })
      const { data, error } = await api.POST('/workspace/delete-all', {
        body: { actionId, confirmationToken },
      })
      if (error || !data) {
        throw error
      }
      return data
    },
  })
}
