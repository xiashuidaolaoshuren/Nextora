import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'
import { toWorkspaceVm } from './toWorkspaceVm'

export function useWorkspace() {
  return useQuery({
    queryKey: ['workspace'],
    queryFn: async () => {
      const { data } = await api.GET('/workspace')
      if (!data) {
        throw new Error('Workspace status unavailable')
      }
      return toWorkspaceVm(data)
    },
  })
}
