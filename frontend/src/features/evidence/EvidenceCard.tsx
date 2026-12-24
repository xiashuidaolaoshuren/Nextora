import { useState } from 'react'
import { useIntl } from 'react-intl'
import { useT } from '../../i18n/useT'
import { formatPartialDate } from '../common/dates'
import type { MessageId } from '../../i18n/messages'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { ProblemBody } from '../../api/problem'
import type { EvidenceVm } from './evidenceVm'
import { usePatchEvidence, useReviewEvidence, type ReviewBody } from './evidenceMutations'
import { EvidenceEditForm, type EvidenceEdits } from './EvidenceEditForm'
import { WithdrawEvidenceDialog } from './WithdrawEvidenceDialog'

const STATUS_LABEL: Record<EvidenceVm['status'], MessageId> = {
  suggested: 'evidence.status.suggested',
  confirmed: 'evidence.status.confirmed',
  rejected: 'evidence.status.rejected',
}

// One Evidence Item. Provenance is shown beside the status so a suggestion always says where it came from.
export function EvidenceCard({ item, onReviewing }: { item: EvidenceVm; onReviewing: () => void }) {
  const t = useT()
  const intl = useIntl()
  const review = useReviewEvidence(item.id)
  const patch = usePatchEvidence(item.id)
  const [editing, setEditing] = useState(false)
  const [withdrawing, setWithdrawing] = useState(false)
  const failure = (review.isError ? review.error : null) ?? (patch.isError ? patch.error : null)
  let source: string
  switch (item.source.kind) {
    case 'manual':
      source = t('evidence.source.manual')
      break
    case 'cv':
      source = t('evidence.source.cv', { name: item.source.name })
      break
    case 'cv_loading':
      source = t('evidence.source.cvLoading')
      break
    case 'cv_pending':
      source = t('evidence.source.cvPending')
      break
    case 'cv_unavailable':
      source = t('evidence.source.cvUnavailable')
      break
    case 'cv_deleted':
      source = t('evidence.source.deletedCv')
      break
  }

  const start = item.startDate ? formatPartialDate(item.startDate, intl.locale) : null
  const end = item.endDate ? formatPartialDate(item.endDate, intl.locale) : null
  const dates =
    start && end
      ? t('evidence.dates.range', { start, end })
      : start
        ? t('evidence.dates.from', { start })
        : end
          ? t('evidence.dates.until', { end })
          : null
  const meta =
    item.organization && dates
      ? t('evidence.meta.orgAndDates', { organization: item.organization, dates })
      : (item.organization ?? dates)

  // Confirming with no edits sends no edits field, so the server keeps the Item exactly as it was.
  function confirm(edits?: EvidenceEdits) {
    decide(edits && Object.keys(edits).length > 0 ? { decision: 'confirm', edits } : { decision: 'confirm' })
  }

  // The page records where focus goes before the request, so a list refresh that drops this card cannot lose it.
  function decide(body: ReviewBody) {
    onReviewing()
    review.mutate(body)
  }

  // A confirmed Item is edited in place with PATCH. Nothing changes its review status.
  function saveConfirmed(edits: EvidenceEdits) {
    if (Object.keys(edits).length === 0) {
      setEditing(false)
      return
    }
    onReviewing()
    patch.mutate(edits, { onSuccess: () => setEditing(false) })
  }

  return (
    <article className="card ev-card" id={`ev-${item.id}`} tabIndex={-1}>
      <div className="od-cluster ev-cluster">
        {item.status === 'suggested' ? <span className="tag st-unknown">{t(STATUS_LABEL[item.status])}</span> : null}
        <span className="muted small">{source}</span>
      </div>
      {editing ? (
        <EvidenceEditForm
          item={item}
          submitLabel={item.status === 'suggested' ? 'evidence.action.saveEdit' : 'evidence.action.saveChanges'}
          busy={review.isPending || patch.isPending}
          onSubmit={(edits) => (item.status === 'suggested' ? confirm(edits) : saveConfirmed(edits))}
          onCancel={() => setEditing(false)}
        />
      ) : (
        <>
          <h4>{item.title}</h4>
          {meta ? <p className="ev-meta muted small">{meta}</p> : null}
          <p className="ev-detail">{item.description}</p>
        </>
      )}
      {item.status === 'suggested' && !editing ? (
        <div className="ev-actions">
          <button type="button" className="btn btn-sm btn-primary" onClick={() => confirm()}>
            {t('evidence.action.confirm')}
          </button>
          <button type="button" className="btn btn-sm" onClick={() => setEditing(true)}>
            {t('evidence.action.editConfirm')}
          </button>
          <button type="button" className="btn btn-sm btn-ghost" onClick={() => decide({ decision: 'reject' })}>
            {t('evidence.action.reject')}
          </button>
        </div>
      ) : null}
      {item.status === 'confirmed' && !editing ? (
        <div className="ev-actions">
          <span className="used-note">{t('evidence.used')}</span>
          <button type="button" className="btn btn-sm btn-ghost" onClick={() => setEditing(true)}>
            {t('evidence.action.edit')}
          </button>
          <button type="button" className="btn btn-sm btn-ghost" onClick={() => setWithdrawing(true)}>
            {t('evidence.action.withdraw')}
          </button>
        </div>
      ) : null}
      {withdrawing ? (
        <WithdrawEvidenceDialog onConfirm={() => decide({ decision: 'withdraw' })} onClose={() => setWithdrawing(false)} />
      ) : null}
      {item.status === 'rejected' ? (
        <div className="ev-actions">
          <span className="unused-note">{t('evidence.unused')}</span>
        </div>
      ) : null}
      {failure ? <ErrorNotice problem={failure as ProblemBody} /> : null}
    </article>
  )
}
