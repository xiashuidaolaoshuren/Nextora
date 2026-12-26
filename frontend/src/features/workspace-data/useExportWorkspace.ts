import { useMutation } from '@tanstack/react-query'
import { api } from '../../api/client'
import { isCompleteExportZip } from './exportZip'

export const EXPORT_FILE_NAME = 'nextora-workspace-v1.zip'

// Downloads the portable ZIP. A failed or truncated response throws before any file is saved.
export function useExportWorkspace() {
  return useMutation({
    mutationFn: async () => {
      const { data, error } = await api.GET('/workspace/export', { parseAs: 'blob' })
      if (error) {
        throw error
      }
      if (!data) {
        throw new Error('Empty export response')
      }
      if (!(await isCompleteExportZip(data))) {
        throw { code: 'EXPORT_UNAVAILABLE', status: 503 }
      }
      const url = URL.createObjectURL(data)
      const link = document.createElement('a')
      link.href = url
      link.download = EXPORT_FILE_NAME
      link.click()
      URL.revokeObjectURL(url)
    },
  })
}
