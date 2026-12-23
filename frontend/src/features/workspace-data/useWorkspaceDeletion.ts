import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export const WORKSPACE_DELETION_QUERY_KEY = ['workspace-deletion'] as const

// The server is the only source of truth for a pending deletion; the browser keeps no copy.
export function useWorkspaceDeletion() {
  return useQuery({
    queryKey: WORKSPACE_DELETION_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET('/workspace/delete-all')
      if (error || !data) {
        throw error
      }
      return data
    },
    // Poll fast while pending, slowly otherwise, so another tab notices a deletion.
    refetchInterval: (query) => (query.state.data?.state === 'pending' ? 2000 : 10000),
  })
}
