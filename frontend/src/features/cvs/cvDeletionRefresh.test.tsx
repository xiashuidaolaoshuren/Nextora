import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'
import { api as apiClient } from '../../api/client'
import { installMockApi } from '../../test/mockApi'
import { useCvVersions } from './useCvVersions'

describe('CV deletion completion', () => {
  it('refreshes applications when a pending CV becomes deleted', async () => {
    const api = installMockApi()
    let listCalls = 0
    api.on('GET', '/cv-versions', () => {
      listCalls += 1
      return {
        body:
          listCalls === 1
            ? [{ id: 'cv-1', lifecycle: 'deletion_pending' }]
            : [{ id: 'cv-1', lifecycle: 'deleted', deletedAt: '2026-12-01T00:00:00Z' }],
      }
    })
    api.on('GET', '/applications', () => ({ body: [] }))

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    )

    // An observed applications query is what gets refetched; the CV hook sits beside it, as on the page.
    renderHook(
      () => {
        useQuery({
          queryKey: ['applications'],
          queryFn: async () => (await apiClient.GET('/applications')).data ?? [],
        })
        return useCvVersions()
      },
      { wrapper },
    )

    // The flip is seen on the next poll (3 seconds), so allow for it.
    await waitFor(
      () => {
        expect(
          api.requests.filter((r) => r.method === 'GET' && r.path === '/applications').length,
        ).toBeGreaterThanOrEqual(2)
      },
      { timeout: 8000 },
    )
  }, 10000)
})
