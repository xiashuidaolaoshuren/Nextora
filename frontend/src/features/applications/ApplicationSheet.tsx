import { useEffect, useRef, useState } from 'react'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import { toApplicationDetailVm } from './applicationVm'
import { DeadlineCell } from './DeadlineCell'
import { ApplicationHistory } from './ApplicationHistory'
import { StatusChanger } from './StatusChanger'
import { useApplication, useApplicationEvents } from './useApplication'
import { useApplicationPatch } from './useApplicationPatch'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

// Non-modal panel over the list, as in the prototype. Its name is the Job title once the attempt loads.
export function ApplicationSheet({ applicationId, onClose }: { applicationId: string; onClose: () => void }) {
  const t = useT()
  const application = useApplication(applicationId)
  const events = useApplicationEvents(applicationId, application.isSuccess)
  const patch = useApplicationPatch(applicationId)
  const closeRef = useRef<HTMLButtonElement>(null)
  // A refused edit remounts the uncontrolled inputs, so they show the saved value again, not the rejected one.
  const [restoreEpoch, setRestoreEpoch] = useState(0)
  const restoreOnError = { onError: () => setRestoreEpoch((n) => n + 1) }

  // Opening an attempt, or switching to another, puts the keyboard inside the sheet; closing it gives
  // focus back to whatever opened it, when that is still on the page.
  useEffect(() => {
    const opener = document.activeElement
    closeRef.current?.focus()
    return () => {
      if (opener instanceof HTMLElement && opener !== document.body && opener.isConnected) {
        opener.focus()
        return
      }
      // No opener (a direct link): use this application's row in the list, else the page itself.
      const row = document.querySelector<HTMLElement>(`[data-application-id="${applicationId}"]`)
      ;(row ?? document.querySelector<HTMLElement>('main'))?.focus()
    }
  }, [applicationId])

  const titleId = 'application-sheet-title'
  const detail = application.data ? toApplicationDetailVm(application.data) : null
  const heading = detail
    ? detail.title.kind === 'untitled'
      ? t('jobs.untitled')
      : detail.title.value
    : t('applications.sheet.fallbackTitle')

  let body
  if (application.isError) {
    body = <ErrorNotice problem={problemOf(application.error)} />
  } else if (!detail || !application.data) {
    body = <p className="muted">{t('applications.loading')}</p>
  } else {
    body = (
      <>
        <section className="sheet-section" aria-labelledby="sheet-status-title">
          <h3 id="sheet-status-title">{t('applications.sheet.status')}</h3>
          <StatusChanger
            applicationId={applicationId}
            currentStatus={application.data.status}
            statusRevision={application.data.statusRevision}
          />
        </section>
        <section className="sheet-section" aria-labelledby="sheet-details-title">
          <h3 id="sheet-details-title">{t('applications.sheet.details')}</h3>
          {patch.isError ? <ErrorNotice problem={problemOf(patch.error)} /> : null}
          <div className="field">
            <label htmlFor="sheet-deadline">{t('applications.sheet.deadline')}</label>
            <input
              key={`deadline-${application.data.updatedAt}-${restoreEpoch}`}
              id="sheet-deadline"
              className="input"
              type="date"
              defaultValue={detail.deadline ?? ''}
              onChange={(event) => patch.mutate({ deadline: event.target.value || null }, restoreOnError)}
            />
            <span className="help">
              <DeadlineCell deadline={detail.deadline} />
            </span>
          </div>
          <div className="field">
            <span className="field-label">{t('applications.column.cv')}</span>
            <span>
              <span>{t('applications.cv.unknown')}</span>
              <span className="cell-sub">{t('applications.cv.notRecorded')}</span>
            </span>
          </div>
          <div className="field">
            <label htmlFor="sheet-notes">{t('applications.sheet.notes')}</label>
            <textarea
              key={`notes-${application.data.updatedAt}-${restoreEpoch}`}
              id="sheet-notes"
              className="textarea"
              defaultValue={detail.notes ?? ''}
              onBlur={(event) => {
                const value = event.target.value
                if (value !== (detail.notes ?? '')) {
                  patch.mutate({ notes: value || null }, restoreOnError)
                }
              }}
            />
          </div>
        </section>
        <section className="sheet-section" aria-labelledby="sheet-history-title">
          <h3 id="sheet-history-title">{t('applications.sheet.history')}</h3>
          <p className="help">{t('applications.sheet.historyHelp')}</p>
          {events.data ? (
            <ApplicationHistory events={events.data} startedAt={detail.createdAt} />
          ) : null}
        </section>
      </>
    )
  }

  return (
    <aside
      className="sheet"
      role="dialog"
      aria-modal="false"
      aria-labelledby={titleId}
      onKeyDown={(event) => {
        // A native dialog inside the sheet (the Applied confirmation) handles its own Escape.
        if (event.key === 'Escape' && !(event.target as Element).closest('dialog')) {
          onClose()
        }
      }}
    >
      <div className="sheet-head">
        <div className="od-fill">
          <p className="muted small">{t('applications.sheet.kicker')}</p>
          <h2 id={titleId}>{heading}</h2>
          {detail?.company ? <p className="muted small">{detail.company}</p> : null}
        </div>
        <button
          ref={closeRef}
          type="button"
          className="icon-btn"
          aria-label={t('applications.sheet.close')}
          onClick={onClose}
        >
          <CloseIcon />
        </button>
      </div>
      <div className="sheet-body">{body}</div>
    </aside>
  )
}
