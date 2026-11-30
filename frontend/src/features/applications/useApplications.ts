import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export const APPLICATIONS_QUERY_KEY = ['applications'] as const

// The whole list is fetched once; search, filter and sort happen on the client.
export function useApplications() {
  return useQuery({
    queryKey: APPLICATIONS_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET('/applications')
      if (error) {
        throw error
      }
      return data ?? []
    },
  })
}
