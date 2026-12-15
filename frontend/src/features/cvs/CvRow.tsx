import { Link } from 'react-router-dom'
import { useIntl } from 'react-intl'
import { formatTimestamp } from '../common/dates'
import { useT } from '../../i18n/useT'
import type { CvVersion } from './useCvVersions'
import { needsManualEvidence, toCvVm } from './cvVm'
import { CvRename } from './CvRename'
import { CvDefaultToggle } from './CvDefaultToggle'
import { CvArchiveButton } from './CvArchiveButton'
import { CvOpenOriginal } from './CvOpenOriginal'
import { SuggestEvidenceButton } from './SuggestEvidenceButton'
import { CvDeleteButton } from './CvDeleteButton'
import { HourglassIcon, InfoIcon, TrashIcon } from '../../ui/icons'

// One CV version. Pending and deleted rows show only the minimal marker: no name, no actions.
export function CvRow({ cv }: { cv: CvVersion }) {
  const t = useT()
  const intl = useIntl()
  const vm = toCvVm(cv)

  if (vm.kind === 'pending') {
    return (
      <article className="cv-row is-deleting" aria-disabled="true">
        <div className="cv-file" aria-hidden="true" />
        <div className="cv-title-block">
          <h3 className="cv-title">
            <HourglassIcon />
            {t('cvs.pending.title')}
          </h3>
          <p className="muted small">{t('cvs.pending.body')}</p>
        </div>
        <div className="cv-actions">
          <button type="button" className="btn btn-sm" disabled>
            {t('cvs.pending.action')}
          </button>
        </div>
      </article>
    )
  }

  if (vm.kind === 'deleted') {
    return (
      <article className="cv-row is-deleted">
        <div className="cv-file" aria-hidden="true" />
        <div className="cv-title-block">
          <h3 className="cv-title">
            <TrashIcon />
            {t('cvs.deleted.title')}
          </h3>
          <p className="muted small">{t('cvs.deleted.body')}</p>
        </div>
      </article>
    )
  }

  return (
    <article className={vm.archived ? 'cv-row is-archived' : 'cv-row'}>
      <div className="cv-file" aria-hidden="true" />
      <div className="cv-title-block">
        <h3 className="cv-title">
          <span>{vm.name}</span>
          {vm.isDefault ? <span className="tag">{t('cvs.tag.default')}</span> : null}
          {vm.archived ? <span className="tag">{t('cvs.tag.archived')}</span> : <span className="tag st-pass">{t('cvs.tag.active')}</span>}
        </h3>
        <p className="cv-meta">{t('cvs.meta.uploaded', { date: formatTimestamp(vm.uploadedAt, intl.locale) })}</p>
      </div>
      <div className="cv-actions">
        <CvRename cvVersionId={vm.id} currentLabel={vm.label ?? ''} />
        <CvDefaultToggle cvVersionId={vm.id} isDefault={vm.isDefault} archived={vm.archived} />
        <CvArchiveButton cvVersionId={vm.id} archived={vm.archived} />
        <CvOpenOriginal cvVersionId={vm.id} fileName={vm.fileName} />
        <CvDeleteButton cvVersionId={vm.id} name={vm.name} />
      </div>
      <div className="cv-extra">
        {needsManualEvidence(cv) ? (
          <p className="banner b-unknown">
            <InfoIcon />
            {t(vm.extractionState === 'failed' ? 'cvs.failedText.body' : 'cvs.lowText.body')}
            <Link className="link" to="/evidence">
              {t('cvs.lowText.link')}
            </Link>
          </p>
        ) : null}
        <div data-mount="cv-suggestions" data-cv-version-id={vm.id}>
          {needsManualEvidence(cv) ? null : <SuggestEvidenceButton cvVersionId={vm.id} />}
        </div>
      </div>
    </article>
  )
}
