import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { invalidateAssessments } from '../matching/assessmentQueries'
import { PROFILE_QUERY_KEY, currentProfile } from './useProfile'

export type PatchProfileBody = components['schemas']['PatchProfileRequest']
export type Profile = components['schemas']['Profile']

// A body, or a function of the newest saved Profile, which is evaluated when this save actually runs.
export type PatchProfileInput = PatchProfileBody | ((current: Profile) => PatchProfileBody)

// Profile saves share one scope, so they run one after another. Each later save sees the result of the one before.
export const PROFILE_MUTATION_SCOPE = { id: 'profile' } as const

// Sends only the facts a Candidate changed. The server returns the saved Profile, which replaces the cached one.
export function useProfilePatch() {
  const queryClient = useQueryClient()
  return useMutation({
    scope: PROFILE_MUTATION_SCOPE,
    mutationFn: async (input: PatchProfileInput) => {
      // A refresh already in flight could bring back an older Profile. Drop it before reading the list.
      await queryClient.cancelQueries({ queryKey: PROFILE_QUERY_KEY })
      const body = typeof input === 'function' ? input(await currentProfile(queryClient)) : input
      const { data, error } = await api.PATCH('/profile', { body })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty profile response')
      }
      return data
    },
    onSuccess: async (updated) => {
      await queryClient.cancelQueries({ queryKey: PROFILE_QUERY_KEY })
      queryClient.setQueryData(PROFILE_QUERY_KEY, updated)
      await invalidateAssessments(queryClient)
    },
  })
}
