import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { IntlProvider } from 'react-intl'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import en from '../i18n/catalogs/en.json'
import { formattingLocale } from '../i18n/locale'
import { JobDraftProvider } from '../features/jobs/JobDraftContext'

// Renders a feature inside the same providers the app uses, at a given route.
// Retries are off so a failing request fails the test immediately.
export function renderAt(
  ui: ReactElement,
  { path = '/jobs', routePattern = '/*' }: { path?: string; routePattern?: string } = {},
) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <IntlProvider locale={formattingLocale('en')} defaultLocale="en" messages={en}>
        <JobDraftProvider>
          <MemoryRouter initialEntries={[path]}>
            <Routes>
              <Route path={routePattern} element={ui} />
            </Routes>
          </MemoryRouter>
        </JobDraftProvider>
      </IntlProvider>
    </QueryClientProvider>,
  )
}
