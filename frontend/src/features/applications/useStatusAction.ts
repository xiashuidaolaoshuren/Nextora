import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { APPLICATIONS_QUERY_KEY } from './useApplications'
import { applicationEventsQueryKey, applicationQueryKey } from './useApplication'

export type StatusActionBody = components['schemas']['StatusActionRequest']
export type StatusActionOutcome = components['schemas']['StatusActionResult']

// One status action. The action id is chosen by the caller so a retry can reuse it.
export function useStatusAction(applicationId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: StatusActionBody): Promise<StatusActionOutcome> => {
      const { data, error } = await api.POST('/applications/{id}/status-actions', {
        params: { path: { id: applicationId } },
        body,
      })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty status action response')
      }
      return data
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: applicationQueryKey(applicationId) }),
        queryClient.invalidateQueries({ queryKey: applicationEventsQueryKey(applicationId) }),
        queryClient.invalidateQueries({ queryKey: APPLICATIONS_QUERY_KEY }),
      ])
    },
  })
}
