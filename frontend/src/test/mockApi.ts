import { vi } from 'vitest'

export interface RecordedRequest {
  method: string
  path: string
  headers: Headers
  body: unknown
}

export type Responder = (
  req: RecordedRequest,
) => MaybePromise<{ status?: number; body?: unknown } | Response>

type MaybePromise<T> = T | Promise<T>

export interface MockApi {
  requests: RecordedRequest[]
  on(method: string, path: string, responder: Responder): void
}

// Route table for the openapi-fetch client. Matches on method and exact path (without /api/v1).
// Unknown routes fail loudly so an unexpected request breaks the test.
export function installMockApi(): MockApi {
  const routes = new Map<string, Responder>()
  const requests: RecordedRequest[] = []

  const fetchMock = vi.fn(async (input: Request) => {
    const url = new URL(input.url)
    const path = url.pathname.replace(/^\/api\/v1/, '')
    const method = input.method.toUpperCase()
    const text = method === 'GET' || method === 'DELETE' ? '' : await input.clone().text()
    const body = text ? safeJson(text) : undefined
    const record: RecordedRequest = { method, path, headers: input.headers, body }
    requests.push(record)

    const responder = routes.get(`${method} ${path}`)
    if (!responder) {
      throw new Error(`Unmocked request: ${method} ${path}`)
    }
    const result = await responder(record)
    if (result instanceof Response) {
      return result
    }
    const status = result.status ?? 200
    const payload = result.body
    return new Response(payload === undefined ? null : JSON.stringify(payload), {
      status,
      headers: payload === undefined ? {} : { 'Content-Type': contentType(status, payload) },
    })
  })

  vi.stubGlobal('fetch', fetchMock)

  return {
    requests,
    on(method, path, responder) {
      routes.set(`${method.toUpperCase()} ${path}`, responder)
    },
  }
}

function contentType(status: number, payload: unknown): string {
  // Errors use Problem Details; successful bodies use plain JSON.
  if (status >= 400 && payload && typeof payload === 'object' && 'code' in payload) {
    return 'application/problem+json'
  }
  return 'application/json'
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text)
  } catch {
    return text
  }
}
