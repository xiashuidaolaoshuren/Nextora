import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export function matchQueryKey(jobId: string) {
  return ['match', jobId] as const
}

const REFRESH_POLL_MS = 3000

// A plain read while the server reports a refresh running. It never starts a check, and it stops once the refresh settles.
export function matchRefetchInterval(data: { fit?: { refreshing?: boolean } } | undefined): number | false {
  return data?.fit?.refreshing ? REFRESH_POLL_MS : false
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
    refetchInterval: (query) => matchRefetchInterval(query.state.data),
  })
}
