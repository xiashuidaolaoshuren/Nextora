import { useId } from 'react'
import { useIntl } from 'react-intl'
import { Link } from 'react-router-dom'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { formatTimestamp } from '../common/dates'
import { useEvidence } from '../evidence/useEvidence'
import { type FitRowVm, type FitStateVm, type SupportVm, toFitVm } from './fitVm'
import { FitRefresh } from './FitRefresh'

type FitView = components['schemas']['FitView']
type Job = components['schemas']['Job']

const STATE_TAG: Record<FitStateVm, { id: MessageId; cls: string }> = {
  notRun: { id: 'fit.state.notRun', cls: 'st-notrun' },
  current: { id: 'fit.state.current', cls: 'st-current' },
  stale: { id: 'fit.state.stale', cls: 'st-stale' },
  unable: { id: 'fit.state.unable', cls: 'st-unable' },
  missingInputs: { id: 'fit.state.missing', cls: 'st-unknown' },
}

const REFRESHING_TAG = { id: 'fit.state.refreshing', cls: 'st-pending' } as const satisfies { id: MessageId; cls: string }

const SUPPORT_TAG: Record<SupportVm, { id: MessageId; cls: string }> = {
  direct: { id: 'fit.support.direct', cls: 'st-direct' },
  transferable: { id: 'fit.support.transferable', cls: 'st-transfer' },
  none: { id: 'fit.support.none', cls: 'st-none' },
  unable_to_assess: { id: 'fit.support.unable', cls: 'st-unable' },
}

// Evidence fit for one Job. It shows what the server settled and never starts a check by itself.
export function FitPanel({ job, fit }: { job: Job; fit: FitView }) {
  const t = useT()
  const intl = useIntl()
  const headingId = useId()
  const previousId = useId()
  const evidence = useEvidence()
  const titles = new Map((evidence.data ?? []).map((item) => [item.id, item.title]))
  const revisionKnown = typeof job.requirementsRevision === 'number'
  const hasSettledRows = fit.state === 'current' || fit.state === 'unable_to_assess'
  const outOfSync =
    revisionKnown && hasSettledRows && fit.inputRevision.jobRequirementsRevision !== job.requirementsRevision
  const effectiveFit = outOfSync ? { ...fit, refreshing: true, previous: undefined } : fit
  const vm = toFitVm(effectiveFit, job.requirements ?? [], titles)
  const stateTag = vm.refreshing ? REFRESHING_TAG : STATE_TAG[vm.state]
  const reason = vm.reasonId ? t(vm.reasonId) : ''

  return (
    <section className="card match-section" aria-labelledby={headingId}>
      <div className="card-head">
        <div className="od-fill">
          <h3 id={headingId}>{t('fit.title')}</h3>
          <p className="muted small">{t('fit.description')}</p>
        </div>
        <span className={`tag ${stateTag.cls}`}>{t(stateTag.id)}</span>
      </div>
      {vm.state === 'notRun' && !vm.refreshing ? (
        <div className="card-body">
          <p className="banner-title">{t('fit.notRun.title')}</p>
          <p className="muted small">{t('fit.notRun.body')}</p>
          <FitRefresh jobId={job.id} />
        </div>
      ) : (
        <div className={`fit-body ${vm.state === 'stale' ? 'is-stale' : ''} ${vm.refreshing ? 'is-running' : ''}`}>
          {vm.refreshing ? (
            <div className="banner b-pending fit-banner">
              <div>
                <p className="banner-title">{t('fit.refreshing.title')}</p>
                <p className="small">{t('fit.refreshing.body')}</p>
              </div>
            </div>
          ) : null}
          {!vm.refreshing && vm.state === 'stale' ? (
            <div className="banner b-stale fit-banner" role="note">
              <div className="od-fill">
                <p className="banner-title">{t('fit.stale.title')}</p>
                {reason ? <p className="small">{reason}</p> : null}
                <div className="fit-banner-action">
                  <FitRefresh jobId={job.id} variant="stale" />
                </div>
              </div>
            </div>
          ) : null}
          {!vm.refreshing && (vm.state === 'unable' || vm.state === 'missingInputs') ? (
            <div className="banner b-unknown fit-banner">
              <div className="od-fill">
                <p className="banner-title">
                  {t(vm.state === 'unable' ? 'fit.unable.title' : 'fit.missing.title')}
                </p>
                {reason ? <p className="small">{reason}</p> : null}
                {vm.state === 'unable' ? (
                  <div className="fit-banner-action">
                    <FitRefresh jobId={job.id} variant="retry" />
                  </div>
                ) : null}
              </div>
            </div>
          ) : null}
          <FitRows rows={vm.must} title="job.requirements.mustHave" />
          <FitRows rows={vm.nice} title="job.requirements.niceToHave" />
          {vm.previous ? (
            <section className="fit-previous" aria-labelledby={previousId}>
              <h4 id={previousId} className="fit-group-title">
                {t('fit.previous.title', { date: formatTimestamp(vm.previous.computedAt, intl.locale) })}
              </h4>
              <FitRows rows={vm.previous.must} title="job.requirements.mustHave" />
              <FitRows rows={vm.previous.nice} title="job.requirements.niceToHave" />
            </section>
          ) : null}
          {!vm.refreshing && vm.state === 'current' ? (
            <div className="fit-banner fit-refresh-current">
              <FitRefresh jobId={job.id} variant="current" />
            </div>
          ) : null}
        </div>
      )}
    </section>
  )
}

function FitRows({ rows, title }: { rows: FitRowVm[]; title: MessageId }) {
  const t = useT()
  if (rows.length === 0) {
    return null
  }
  return (
    <>
      <p className="fit-group-title">{t(title)}</p>
      <ul className="fit-rows">
        {rows.map((row) => (
          <FitRowItem key={row.requirementId} row={row} />
        ))}
      </ul>
    </>
  )
}

function FitRowItem({ row }: { row: FitRowVm }) {
  const t = useT()
  const support = SUPPORT_TAG[row.support]
  return (
    <li className="fit-row">
      <div>
        <span className="fit-req">{row.text}</span>
        {row.reasonId ? (
          <div className="unable-box">
            <span>{t(row.reasonId)}</span>
          </div>
        ) : null}
        {row.citations.length > 0 ? (
          <div className="fit-ev">
            {row.citations.map((citation) =>
              citation.title ? (
                <Link key={citation.evidenceId} className="ev-chip" to={`/evidence/${citation.evidenceId}`}>
                  <span className="od-truncate">{citation.title}</span>
                </Link>
              ) : (
                <span key={citation.evidenceId} className="ev-chip">
                  {t('fit.citation.missing')}
                </span>
              ),
            )}
          </div>
        ) : null}
        {row.note ? <p className="fit-note">{row.note}</p> : null}
      </div>
      <div className="fit-support">
        <span className={`tag ${support.cls}`}>{t(support.id)}</span>
      </div>
    </li>
  )
}
