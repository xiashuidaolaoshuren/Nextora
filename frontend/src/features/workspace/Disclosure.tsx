import { useState } from 'react'
import { useT } from '../../i18n/useT'
import { useWorkspace } from './useWorkspace'

export const DISCLOSURE_KEY = 'nextora.disclosure.dismissedVersion'

function readDismissed(): string | null {
  try {
    return globalThis.localStorage?.getItem(DISCLOSURE_KEY) ?? null
  } catch {
    return null
  }
}

function storeDismissed(version: string) {
  try {
    globalThis.localStorage?.setItem(DISCLOSURE_KEY, version)
  } catch {
    // Storage can be unavailable; the disclosure still works for this page view.
  }
}

export function Disclosure({ onDismissed }: { onDismissed?: () => void }) {
  const t = useT()
  const { data } = useWorkspace()
  const [dismissed, setDismissed] = useState(() => readDismissed())

  if (!data) {
    return null
  }

  const version = String(data.disclosureVersion)
  if (dismissed === version) {
    return null
  }

  return (
    <section className="card card-pad disclosure-card" aria-labelledby="disclosure-title">
      <h2 id="disclosure-title" className="card-title">
        {t('disclosure.title')}
      </h2>
      <p>{t('disclosure.storage')}</p>
      <p>{t('disclosure.model')}</p>
      <p>{t('disclosure.retention')}</p>
      <button
        type="button"
        className="btn"
        onClick={() => {
          storeDismissed(version)
          setDismissed(version)
          onDismissed?.()
        }}
      >
        {t('disclosure.dismiss')}
      </button>
    </section>
  )
}
