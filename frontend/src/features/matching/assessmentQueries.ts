import type { QueryClient } from '@tanstack/react-query'
import { JOBS_QUERY_KEY } from '../jobs/useJobs'

// A Profile or Job edit changes advisory results, so every visible check and list summary is refetched.
// Results are never reused as current after an edit.
export function invalidateAssessments(queryClient: QueryClient): Promise<unknown> {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: ['match'] }),
    queryClient.invalidateQueries({ queryKey: JOBS_QUERY_KEY }),
  ])
}
