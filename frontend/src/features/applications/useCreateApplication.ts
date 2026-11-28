import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { APPLICATIONS_QUERY_KEY } from './useApplications'

export type CreateApplicationBody = components['schemas']['CreateApplicationRequest']

// Creates one attempt. Several attempts may exist for the same Job; nothing is merged.
export function useCreateApplication() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: CreateApplicationBody) => {
      const { data, error } = await api.POST('/applications', { body })
      if (error) {
        throw error
      }
      return data
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: APPLICATIONS_QUERY_KEY })
    },
  })
}
