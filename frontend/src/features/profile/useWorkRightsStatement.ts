import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { invalidateAssessments } from '../matching/assessmentQueries'
import { PROFILE_QUERY_KEY } from './useProfile'
import { PROFILE_MUTATION_SCOPE } from './useProfilePatch'

export type StatementId = components['schemas']['ApplyWorkRightsStatementRequest']['statementId']

// Applies one situation shortcut. The server sets only the facts that statement states.
export function useWorkRightsStatement() {
  const queryClient = useQueryClient()
  return useMutation({
    scope: PROFILE_MUTATION_SCOPE,
    mutationFn: async (statementId: StatementId) => {
      const { data, error } = await api.POST('/profile/work-rights-statement', { body: { statementId } })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty profile response')
      }
      return data
    },
    onSuccess: async (updated) => {
      queryClient.setQueryData(PROFILE_QUERY_KEY, updated)
      await invalidateAssessments(queryClient)
    },
  })
}
