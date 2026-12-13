import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type CvVersion = components['schemas']['CvVersion']

export const CV_VERSIONS_QUERY_KEY = ['cv-versions'] as const

// Deletion cleanup runs in a local worker about every 2 seconds, so the list is refreshed at that pace only while
// a deletion is pending. With nothing pending the list is not polled.
export const CV_DELETION_POLL_MS = 3000

export function cvListRefetchInterval(list: CvVersion[] | undefined): number | false {
  return list?.some((cv) => cv.lifecycle === 'deletion_pending') ? CV_DELETION_POLL_MS : false
}

export function useCvVersions() {
  const client = useQueryClient()
  const previous = useRef<Map<string, CvVersion['lifecycle']> | null>(null)
  const query = useQuery({
    queryKey: CV_VERSIONS_QUERY_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET('/cv-versions')
      if (error) {
        throw error
      }
      return data ?? []
    },
    refetchInterval: (query) => cvListRefetchInterval(query.state.data),
  })

  // A pending deletion that completes changes the pinned-CV labels on Applications, so those are refreshed.
  const list = query.data
  useEffect(() => {
    if (!list) {
      return
    }
    const before = previous.current
    previous.current = new Map(list.map((cv) => [cv.id, cv.lifecycle]))
    if (before && list.some((cv) => cv.lifecycle === 'deleted' && before.get(cv.id) === 'deletion_pending')) {
      void client.invalidateQueries({ queryKey: ['applications'] })
      void client.invalidateQueries({ queryKey: ['application'] })
    }
  }, [list, client])

  return query
}
