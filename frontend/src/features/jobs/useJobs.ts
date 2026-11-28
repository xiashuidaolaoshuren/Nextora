import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export const JOBS_QUERY_KEY = ['jobs'] as const

export function useJobs() {
  return useQuery({
    queryKey: JOBS_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET('/jobs')
      if (error) {
        throw error
      }
      return data ?? []
    },
  })
}
