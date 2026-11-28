import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { APPLICATIONS_QUERY_KEY } from './useApplications'
import { applicationQueryKey } from './useApplication'

export type PatchApplicationBody = components['schemas']['PatchApplicationRequest']

// Sends only the fields given. Omitted fields are unchanged; null clears deadline or notes. Status never changes here.
export function useApplicationPatch(applicationId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: PatchApplicationBody) => {
      const { data, error } = await api.PATCH('/applications/{id}', {
        params: { path: { id: applicationId } },
        body,
      })
      if (error) {
        throw error
      }
      return data
    },
    onSuccess: async (updated) => {
      if (updated) {
        queryClient.setQueryData(applicationQueryKey(applicationId), updated)
      }
      await queryClient.invalidateQueries({ queryKey: APPLICATIONS_QUERY_KEY })
    },
  })
}
