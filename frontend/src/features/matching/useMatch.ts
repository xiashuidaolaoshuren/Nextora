import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export function matchQueryKey(jobId: string) {
  return ['match', jobId] as const
}

// Live advisory results for one Job. The server computes them; nothing is cached as current across edits.
export function useMatch(jobId: string) {
  return useQuery({
    queryKey: matchQueryKey(jobId),
    queryFn: async () => {
      const { data, error } = await api.GET('/jobs/{id}/match', { params: { path: { id: jobId } } })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty match response')
      }
      return data
    },
  })
}
