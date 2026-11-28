import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export const applicationQueryKey = (id: string) => ['application', id] as const
export const applicationEventsQueryKey = (id: string) => ['application', id, 'events'] as const

export function useApplication(id: string) {
  return useQuery({
    queryKey: applicationQueryKey(id),
    queryFn: async () => {
      const { data, error } = await api.GET('/applications/{id}', { params: { path: { id } } })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty application response')
      }
      return data
    },
  })
}

// Events are loaded only once the attempt itself is known, so a missing attempt makes no second request.
export function useApplicationEvents(id: string, enabled: boolean) {
  return useQuery({
    queryKey: applicationEventsQueryKey(id),
    enabled,
    queryFn: async () => {
      const { data, error } = await api.GET('/applications/{id}/events', { params: { path: { id } } })
      if (error) {
        throw error
      }
      return data ?? []
    },
  })
}
