import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { IntlProvider } from 'react-intl'
import { BrowserRouter, Route, Routes } from 'react-router-dom'
import { ApplicationsPage } from '../features/applications/ApplicationsPage'
import { CVsPage } from '../features/cvs/CVsPage'
import { EvidencePage } from '../features/evidence/EvidencePage'
import { JobDraftProvider } from '../features/jobs/JobDraftContext'
import { JobDetailPage } from '../features/jobs/JobDetailPage'
import { JobsPage } from '../features/jobs/JobsPage'
import { ProfilePage } from '../features/profile/ProfilePage'
import { SettingsPage } from '../features/workspace-data/SettingsPage'
import { WorkspaceDeletionGate } from '../features/workspace-data/WorkspaceDeletionGate'
import en from '../i18n/catalogs/en.json'
import { formattingLocale, LOCALE_STORAGE_KEY, resolveLocale } from '../i18n/locale'
import { messagesFor } from '../i18n/messages'
import { pseudoLocalize } from '../i18n/pseudo'
import { AppShell } from './AppShell'
import { NotFoundPage } from './NotFoundPage'

function readStoredLocale(): string | null {
  try {
    return globalThis.localStorage?.getItem(LOCALE_STORAGE_KEY) ?? null
  } catch {
    return null
  }
}

function initialLocale(): string {
  const fromQuery = new URLSearchParams(globalThis.location?.search ?? '').get('locale')
  return resolveLocale({
    stored: fromQuery ?? readStoredLocale(),
    navigatorLanguages: globalThis.navigator?.languages ?? [],
  })
}

export function App() {
  const [client] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: 1 } } }),
  )
  const [locale] = useState(initialLocale)
  const [messages] = useState(() =>
    messagesFor(locale, { 'en-XA': pseudoLocalize(en) }),
  )

  useEffect(() => {
    document.documentElement.lang = locale
  }, [locale])

  return (
    <QueryClientProvider client={client}>
      <IntlProvider
        locale={formattingLocale(locale)}
        defaultLocale="en"
        messages={messages}
      >
        <JobDraftProvider>
          <BrowserRouter>
            <Routes>
              <Route element={<WorkspaceDeletionGate><AppShell /></WorkspaceDeletionGate>}>
                <Route index element={<JobsPage />} />
                <Route path="jobs" element={<JobsPage />} />
                <Route path="jobs/:jobId" element={<JobDetailPage />} />
                <Route path="applications" element={<ApplicationsPage />} />
                <Route path="applications/:applicationId" element={<ApplicationsPage />} />
                <Route path="evidence/*" element={<EvidencePage />} />
                <Route path="cvs/*" element={<CVsPage />} />
                <Route path="profile/*" element={<ProfilePage />} />
                <Route path="settings" element={<SettingsPage />} />
                <Route path="*" element={<NotFoundPage />} />
              </Route>
            </Routes>
          </BrowserRouter>
        </JobDraftProvider>
      </IntlProvider>
    </QueryClientProvider>
  )
}
