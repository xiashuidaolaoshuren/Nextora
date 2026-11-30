import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export function jobQueryKey(id: string) {
  return ['job', id] as const
}

export function useJob(id: string) {
  return useQuery({
    queryKey: jobQueryKey(id),
    queryFn: async () => {
      const { data, error } = await api.GET('/jobs/{id}', { params: { path: { id } } })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty job response')
      }
      return data
    },
  })
}
