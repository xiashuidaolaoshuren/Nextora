import { useRef, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import type { ProblemBody } from '../../api/problem'
import { issueConfirmation } from '../common/confirmation'
import { useT } from '../../i18n/useT'
import {
  applicationStatuses,
  statusMessageId,
  type Application,
  type ApplicationStatus,
} from './applicationVm'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { ConfirmAppliedDialog } from './ConfirmAppliedDialog'
import { applicationEventsQueryKey, applicationQueryKey } from './useApplication'
import { APPLICATIONS_QUERY_KEY } from './useApplications'
import { useStatusAction, type StatusActionBody } from './useStatusAction'

// Pick any status, one step or many. The picker is a pressed-state group, not an ordered stepper.
// Moving to Applied needs an explicit approval, bound to this exact action, before the action is sent.
export function StatusChanger({
  applicationId,
  currentStatus,
  statusRevision,
}: {
  applicationId: string
  currentStatus: ApplicationStatus
  statusRevision: number
}) {
  const t = useT()
  const [pick, setPick] = useState<ApplicationStatus | null>(null)
  const [note, setNote] = useState('')
  const [pending, setPending] = useState<StatusActionBody | null>(null)
  const [stale, setStale] = useState<ApplicationStatus | null>(null)
  // The action in flight or failed. Try again re-sends exactly this, with the same action id and token.
  const [attempt, setAttempt] = useState<StatusActionBody | null>(null)
  const queryClient = useQueryClient()
  const action = useStatusAction(applicationId)
  const optionRefs = useRef(new Map<ApplicationStatus, HTMLButtonElement>())

  const target = pick ?? currentStatus
  const canSave = pick !== null && pick !== currentStatus

  // A stale view changes nothing. Show what the server holds now, and let the Candidate choose again.
  // A conflicting action id or a refused confirmation ends this attempt, so the next change is built afresh.
  function onActionError(error: unknown) {
    const problem = error as ProblemBody | undefined
    if (problem?.code === 'ACTION_ID_CONFLICT' || problem?.code === 'CONFIRMATION_REQUIRED') {
      setAttempt(null)
      return
    }
    if (problem?.code !== 'STATUS_STALE' || !problem.currentStatus || typeof problem.statusRevision !== 'number') {
      return
    }
    const current = problem.currentStatus as ApplicationStatus
    const revision = problem.statusRevision
    setStale(current)
    setPick(null)
    setAttempt(null)
    queryClient.setQueryData(applicationQueryKey(applicationId), (old: Application | undefined) =>
      old ? { ...old, status: current, statusRevision: revision } : old,
    )
    // The change that made this view stale is in the history and the list; fetch it, but never resend the action.
    void queryClient.invalidateQueries({ queryKey: applicationEventsQueryKey(applicationId) })
    void queryClient.invalidateQueries({ queryKey: APPLICATIONS_QUERY_KEY })
  }

  const approve = useMutation({
    mutationFn: async (body: StatusActionBody) =>
      issueConfirmation({
        purpose: 'application_applied',
        resourceId: applicationId,
        actionId: body.actionId,
        expectedRevision: body.expectedStatusRevision,
        intent: { toStatus: 'applied', note: body.note ?? null },
      }),
    onSuccess: (confirmationToken, body) => {
      setPending(null)
      const full: StatusActionBody = { ...body, confirmationToken }
      setAttempt(full)
      sendAttempt(full)
    },
  })

  function sendAttempt(body: StatusActionBody) {
    action.mutate(body, {
      onSuccess: (result) => {
        setAttempt(null)
        setPick(null)
        setNote('')
        // Save is disabled once nothing is left to change, which would drop focus; keep it in the picker.
        optionRefs.current.get(result.currentStatus as ApplicationStatus)?.focus()
      },
      onError: onActionError,
    })
  }

  function save() {
    if (!pick) {
      return
    }
    const trimmed = note.trim()
    const body: StatusActionBody = {
      actionId: crypto.randomUUID(),
      expectedStatusRevision: statusRevision,
      toStatus: pick,
      ...(trimmed ? { note: trimmed } : {}),
    }
    if (pick === 'applied') {
      setPending(body)
      return
    }
    setAttempt(body)
    sendAttempt(body)
  }

  const approvalError = approve.isError ? (approve.error as ProblemBody) : null
  const showRetry = action.isError && attempt !== null && !stale
  // Coded refusals that end the attempt; a stale view and a lost response have their own notices.
  const actionProblem =
    action.isError && attempt === null && !stale ? (action.error as ProblemBody) : null
  const replay = action.isSuccess && action.data.replayed ? action.data : null

  return (
    <div className="status-changer">
      {stale ? (
        <div className="banner b-pending" role="alert">
          <div className="od-fill">
            <p className="banner-title">
              {t('applications.stale.title', { status: t(statusMessageId(stale)) })}
            </p>
            <p className="small">{t('applications.stale.noChange')}</p>
          </div>
        </div>
      ) : null}
      <div className="status-grid" role="group" aria-label={t('applications.sheet.status')}>
        {applicationStatuses.map((code) => (
          <button
            key={code}
            ref={(button) => {
              if (button) {
                optionRefs.current.set(code, button)
              } else {
                optionRefs.current.delete(code)
              }
            }}
            type="button"
            className="status-opt"
            aria-pressed={target === code}
            onClick={() => {
              setPick(code)
              setStale(null)
            }}
          >
            {t(statusMessageId(code))}
            {currentStatus === code ? <span className="cur">{t('applications.sheet.current')}</span> : null}
          </button>
        ))}
      </div>
      <div className="field">
        <label htmlFor="status-note">{t('applications.sheet.statusNote')}</label>
        <input
          id="status-note"
          className="input"
          type="text"
          value={note}
          onChange={(event) => setNote(event.target.value)}
        />
      </div>
      {replay ? (
        <div className="banner b-pass" role="status">
          <div>
            <p className="banner-title">
              {t('applications.replay.title', { status: t(statusMessageId(replay.currentStatus as ApplicationStatus)) })}
            </p>
            <p className="small">{t('applications.replay.noEvent')}</p>
          </div>
        </div>
      ) : null}
      {actionProblem ? (
        <div className="banner b-unknown">
          <ErrorNotice problem={actionProblem} />
        </div>
      ) : null}
      {showRetry ? (
        <div className="banner b-unknown" role="alert">
          <div className="od-fill">
            <p className="small">{t('applications.retry.notSaved')}</p>
            <button type="button" className="btn btn-sm" onClick={() => attempt && sendAttempt(attempt)}>
              {t('applications.error.retry')}
            </button>
          </div>
        </div>
      ) : null}
      <button type="button" className="btn btn-primary" disabled={!canSave || action.isPending} onClick={save}>
        {t('applications.sheet.saveStatus')}
      </button>
      <ConfirmAppliedDialog
        open={pending !== null}
        pending={approve.isPending}
        error={approvalError}
        onCancel={() => {
          setPending(null)
          approve.reset()
        }}
        onConfirm={() => {
          if (pending) {
            approve.mutate(pending)
          }
        }}
      />
    </div>
  )
}
