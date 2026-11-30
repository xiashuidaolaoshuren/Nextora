import createClient from 'openapi-fetch'
import type { paths } from './schema'

// Same-origin transport: the origin comes from the page, never from configuration.
const origin = globalThis.location?.origin ?? ''

export const api = createClient<paths>({
  baseUrl: `${origin}/api/v1`,
  fetch: (request: Request) => globalThis.fetch(request),
})
