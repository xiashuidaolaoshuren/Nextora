import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'
import { installMockApi } from '../../test/mockApi'
import { useJobPatch } from '../jobs/useJobPatch'
import { useWorkRightsStatement } from '../profile/useWorkRightsStatement'

const JOB_ID = '22222222-2222-4222-8222-222222222222'

function setup() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  )
  queryClient.setQueryData(['match', JOB_ID], { jobId: JOB_ID })
  queryClient.setQueryData(['jobs'], [])
  return { queryClient, wrapper }
}

describe('assessment refresh after edits', () => {
  it('refetches the match and the list after a work-rights statement is applied', async () => {
    const api = installMockApi()
    api.on('POST', '/profile/work-rights-statement', () => ({ body: { languages: [] } }))
    const { queryClient, wrapper } = setup()

    const { result } = renderHook(() => useWorkRightsStatement(), { wrapper })
    await result.current.mutateAsync('hk_permanent_resident')

    await waitFor(() => expect(queryClient.getQueryState(['match', JOB_ID])?.isInvalidated).toBe(true))
    expect(queryClient.getQueryState(['jobs'])?.isInvalidated).toBe(true)
  })

  it('refetches the match and the list after a Job field is corrected', async () => {
    const api = installMockApi()
    api.on('PATCH', `/jobs/${JOB_ID}`, () => ({ body: { id: JOB_ID, status: 'manual', title: 'Corrected' } }))
    const { queryClient, wrapper } = setup()

    const { result } = renderHook(() => useJobPatch(JOB_ID), { wrapper })
    await result.current.mutateAsync({ fields: { title: 'Corrected' } })

    await waitFor(() => expect(queryClient.getQueryState(['match', JOB_ID])?.isInvalidated).toBe(true))
    expect(queryClient.getQueryState(['jobs'])?.isInvalidated).toBe(true)
  })
})
