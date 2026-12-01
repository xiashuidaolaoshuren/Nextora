import { useQuery, type QueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'

export const PROFILE_QUERY_KEY = ['profile'] as const

export async function fetchProfile() {
  const { data, error } = await api.GET('/profile')
  if (error) {
    throw error
  }
  if (!data) {
    throw new Error('Empty profile response')
  }
  return data
}

// The newest saved Profile. Lists are computed from it, never from a stale render.
export function currentProfile(queryClient: QueryClient) {
  return queryClient.ensureQueryData({ queryKey: PROFILE_QUERY_KEY, queryFn: fetchProfile })
}

export function useProfile() {
  return useQuery({
    queryKey: PROFILE_QUERY_KEY,
    queryFn: fetchProfile,
  })
}
