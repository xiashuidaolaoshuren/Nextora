import { useMutation, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import { issueConfirmation } from '../common/confirmation'
import type { operations } from '../../api/schema'
import { CV_VERSIONS_QUERY_KEY, type CvVersion } from './useCvVersions'

// Uploads are multipart. The body is a FormData, so the browser sets the boundary; no Content-Type is set here.
export function useUploadCv() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (file: File) => {
      const form = new FormData()
      form.append('file', file)
      // The generated type describes the file field as a string; the serializer below sends the FormData unchanged.
      const { data, error } = await api.POST('/cv-versions', {
        body: form as never,
        bodySerializer: () => form,
      })
      if (error) {
        throw error
      }
      return data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: CV_VERSIONS_QUERY_KEY }),
  })
}

export type PatchCvBody = NonNullable<operations['patchCvVersion']['requestBody']>['content']['application/json']

// Label and archive are separate PATCH fields. Only the fields given change; the file and pins are never touched.
export function useUpdateCv(cvVersionId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: PatchCvBody) => {
      const { data, error } = await api.PATCH('/cv-versions/{id}', {
        params: { path: { id: cvVersionId } },
        body,
      })
      if (error) {
        throw error
      }
      return data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: CV_VERSIONS_QUERY_KEY }),
  })
}

// The default is only a suggestion. Setting or clearing it never changes an Application's pinned CV.
export function useSetDefaultCv() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (cvVersionId: string | null) => {
      const { error } = await api.PUT('/cv-versions/default', { body: { cvVersionId } })
      if (error) {
        throw error
      }
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: CV_VERSIONS_QUERY_KEY }),
  })
}

// Opens the stored original bytes. Only available versions have content; the server answers no-store.
export function useOpenCvOriginal(cvVersionId: string, fileName: string) {
  return useMutation({
    mutationFn: async () => {
      const { data, error } = await api.GET('/cv-versions/{id}/content', {
        params: { path: { id: cvVersionId } },
        parseAs: 'blob',
      })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty CV content response')
      }
      const url = URL.createObjectURL(data as Blob)
      const link = document.createElement('a')
      link.href = url
      link.download = fileName
      link.click()
      URL.revokeObjectURL(url)
    },
  })
}

export type DeleteAttempt = { actionId: string; token: string }

// Permanent delete needs a fresh browser-approved grant. A retry of the same attempt reuses its action id and
// token; only a refusal that the grant or action id is no longer usable starts a new approval.
export function useDeleteCv(cvVersionId: string, attempt: { current: DeleteAttempt | null }) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      if (!attempt.current) {
        const actionId = crypto.randomUUID()
        const token = await issueConfirmation({ purpose: 'cv_delete', resourceId: cvVersionId, actionId, intent: {} })
        attempt.current = { actionId, token }
      }
      const { actionId, token } = attempt.current
      const { data, error } = await api.DELETE('/cv-versions/{id}', {
        params: {
          path: { id: cvVersionId },
          header: { 'X-Action-Id': actionId, 'X-Confirmation-Token': token },
        },
      })
      if (error) {
        const code = (error as { code?: string }).code
        if (code === 'CONFIRMATION_REQUIRED' || code === 'ACTION_ID_CONFLICT') {
          attempt.current = null
        }
        throw error
      }
      attempt.current = null
      return data
    },
    onSuccess: async (pending) => {
      await queryClient.cancelQueries({ queryKey: CV_VERSIONS_QUERY_KEY })
      queryClient.setQueryData<CvVersion[]>(CV_VERSIONS_QUERY_KEY, (old) => {
        if (!old) return old
        let changed = false
        const next = old.map((cv) => {
          if (cv.id !== cvVersionId || cv.lifecycle === 'deleted') return cv
          changed = true
          return { id: pending?.id ?? cvVersionId, lifecycle: 'deletion_pending' as const }
        })
        return changed ? next : old
      })
      await queryClient.invalidateQueries({ queryKey: CV_VERSIONS_QUERY_KEY })
    },
  })
}
