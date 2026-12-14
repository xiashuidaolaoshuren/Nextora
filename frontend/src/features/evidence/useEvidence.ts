import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'

export const EVIDENCE_QUERY_KEY = ['evidence'] as const

export function useEvidence() {
  return useQuery({
    queryKey: EVIDENCE_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET('/evidence')
      if (error) {
        throw error
      }
      return data ?? []
    },
  })
}

// One Item by ID. A missing or foreign ID is the same not-found answer from the server.
export function useEvidenceItem(evidenceId: string) {
  return useQuery({
    queryKey: [...EVIDENCE_QUERY_KEY, evidenceId],
    queryFn: async () => {
      const { data, error } = await api.GET('/evidence/{id}', {
        params: { path: { id: evidenceId } },
      })
      if (error) {
        throw error
      }
      return data
    },
  })
}
