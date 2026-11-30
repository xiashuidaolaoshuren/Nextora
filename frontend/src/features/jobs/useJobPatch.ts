import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { jobQueryKey } from './useJob'
import { JOBS_QUERY_KEY } from './useJobs'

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
      await queryClient.invalidateQueries({ queryKey: JOBS_QUERY_KEY })
    },
  })
}
