import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { invalidateAssessments } from '../matching/assessmentQueries'
import { jobQueryKey } from './useJob'

export type PatchJobBody = components['schemas']['PatchJobRequest']

// Sends only the parts a Candidate changed. The server returns the corrected Job, which replaces the cached view.
export function useJobPatch(jobId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: PatchJobBody) => {
      const { data, error } = await api.PATCH('/jobs/{id}', {
        params: { path: { id: jobId } },
        body,
      })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty job response')
      }
      return data
    },
    onSuccess: async (updated) => {
      queryClient.setQueryData(jobQueryKey(jobId), updated)
      // Job fields feed graduation windows and preferences, so the match is refetched with the list.
      await invalidateAssessments(queryClient)
    },
  })
}
