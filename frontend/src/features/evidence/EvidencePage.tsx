import { useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { PageHead } from '../../ui/PageHead'
import { EmptyState } from '../../ui/EmptyState'
import { InfoIcon, PlusIcon } from '../../ui/icons'
import { useT } from '../../i18n/useT'
import type { MessageId } from '../../i18n/messages'
import { useCvVersions } from '../cvs/useCvVersions'
import { EvidenceCard } from './EvidenceCard'
import { EvidenceDetail } from './EvidenceDetail'
import { cvLookup, KINDS, KIND_TITLE, toEvidenceVm, type EvidenceVm } from './evidenceVm'
import { ManualEvidenceDialog } from './ManualEvidenceDialog'
import { useEvidence } from './useEvidence'

// The three tabs map to the stored statuses: To review is Suggested, Confirmed is Confirmed, Rejected is Rejected.
type Tab = 'review' | 'confirmed' | 'rejected'

const TAB_STATUS: Record<Tab, EvidenceVm['status']> = {
  review: 'suggested',
  confirmed: 'confirmed',
  rejected: 'rejected',
}

const TAB_INFO: Record<Tab, MessageId> = {
  review: 'evidence.info.review',
  confirmed: 'evidence.info.confirmed',
  rejected: 'evidence.info.rejected',
}

const EMPTY_STATE: Record<Tab, { title: MessageId; description: MessageId }> = {
  review: { title: 'evidence.empty.review.title', description: 'evidence.empty.review.description' },
  confirmed: { title: 'evidence.empty.confirmed.title', description: 'evidence.empty.confirmed.description' },
  rejected: { title: 'evidence.empty.rejected.title', description: 'evidence.empty.rejected.description' },
}

// The route /evidence lists the library; /evidence/<id> opens one Item.
export function EvidencePage() {
  const evidenceId = useParams()['*'] ?? ''
  return evidenceId ? <EvidenceDetail evidenceId={evidenceId} /> : <EvidenceLibrary />
}

function EvidenceLibrary() {
  const t = useT()
  const evidence = useEvidence()
  const cvs = useCvVersions()
  const [tab, setTab] = useState<Tab>('review')
  const [adding, setAdding] = useState(false)
  const items = (evidence.data ?? []).map((item) => toEvidenceVm(item, cvLookup(cvs)))
  const counts: Record<Tab, number> = {
    review: items.filter((item) => item.status === TAB_STATUS.review).length,
    confirmed: items.filter((item) => item.status === TAB_STATUS.confirmed).length,
    rejected: items.filter((item) => item.status === TAB_STATUS.rejected).length,
  }
  // In display order: grouped by kind, server order within each group. "Next" below means next on screen.
  const visible = KINDS.flatMap((kind) =>
    items.filter((item) => item.status === TAB_STATUS[tab] && item.kind === kind),
  )

  // Where focus goes after a review: the next card in this tab, or the previous one when the last is reviewed.
  // It is recorded before the request and applied once the refreshed list arrives.
  const focusNext = useRef<string | null>(null)
  useEffect(() => {
    const id = focusNext.current
    if (id) {
      focusNext.current = null
      document.getElementById(`ev-${id}`)?.focus()
    }
  }, [evidence.data])

  function reviewing(id: string) {
    const index = visible.findIndex((item) => item.id === id)
    focusNext.current = visible[index + 1]?.id ?? visible[index - 1]?.id ?? null
  }

  const empty = evidence.isSuccess && items.length === 0

  return (
    <div className="page">
      <PageHead
        titleId="evidence.title"
        descriptionId="evidence.description"
        actions={
          <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>
            <PlusIcon />
            {t('evidence.add.open')}
          </button>
        }
      />
      {adding ? <ManualEvidenceDialog onClose={() => setAdding(false)} /> : null}
      {empty ? (
        <section className="card">
          <EmptyState titleId="evidence.empty.library.title" descriptionId="evidence.empty.library.description">
            <div className="od-row">
              <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>
                <PlusIcon />
                {t('evidence.add.open')}
              </button>
              <Link className="btn" to="/cvs">
                {t('evidence.empty.library.goToCvs')}
              </Link>
            </div>
          </EmptyState>
        </section>
      ) : null}
      {empty ? null : (
        <>
          <div className="filter-tabs" role="group" aria-label={t('evidence.tab.label')}>
            <button type="button" className="filter-tab" aria-pressed={tab === 'review'} onClick={() => setTab('review')}>
              {t('evidence.tab.review', { count: counts.review })}
            </button>
            <button
              type="button"
              className="filter-tab"
              aria-pressed={tab === 'confirmed'}
              onClick={() => setTab('confirmed')}
            >
              {t('evidence.tab.confirmed', { count: counts.confirmed })}
            </button>
            <button type="button" className="filter-tab" aria-pressed={tab === 'rejected'} onClick={() => setTab('rejected')}>
              {t('evidence.tab.rejected', { count: counts.rejected })}
            </button>
          </div>
          <p className="info-line">
            <InfoIcon />
            {t(TAB_INFO[tab])}
          </p>
          {visible.length === 0 ? (
            <section className="card">
              <EmptyState titleId={EMPTY_STATE[tab].title} descriptionId={EMPTY_STATE[tab].description} />
            </section>
          ) : null}
          {KINDS.map((kind) => {
            const group = visible.filter((item) => item.kind === kind)
            if (group.length === 0) {
              return null
            }
            return (
              <section key={kind} className="kind-group" aria-label={t(KIND_TITLE[kind])}>
                <h2 className="kind-title">{t(KIND_TITLE[kind])}</h2>
                {group.map((item) => (
                  <EvidenceCard key={item.id} item={item} onReviewing={() => reviewing(item.id)} />
                ))}
              </section>
            )
          })}
        </>
      )}
    </div>
  )
}
