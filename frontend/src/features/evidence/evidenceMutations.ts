import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { EVIDENCE_QUERY_KEY } from './useEvidence'

export type CreateEvidenceBody = components['schemas']['CreateEvidenceRequest']

export type ReviewBody = components['schemas']['ReviewEvidenceRequest']

// One review decision for one Item. The list reloads after it, so the card leaves the tab it no longer belongs to.
export function useReviewEvidence(evidenceId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: ReviewBody) => {
      const { error } = await api.POST('/evidence/{id}/review', {
        params: { path: { id: evidenceId } },
        body,
      })
      if (error) {
        throw error
      }
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: EVIDENCE_QUERY_KEY }),
  })
}

export type PatchBody = components['schemas']['PatchEvidenceRequest']

// Edits a confirmed Item in place. Review status does not change.
export function usePatchEvidence(evidenceId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: PatchBody) => {
      const { error } = await api.PATCH('/evidence/{id}', {
        params: { path: { id: evidenceId } },
        body,
      })
      if (error) {
        throw error
      }
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: EVIDENCE_QUERY_KEY }),
  })
}

// Manual entry is a confirmation in its own right: the server stores it as confirmed. No model or grant is involved.
export function useCreateEvidence() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: CreateEvidenceBody) => {
      const { data, error } = await api.POST('/evidence', { body })
      if (error) {
        throw error
      }
      return data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: EVIDENCE_QUERY_KEY }),
  })
}
