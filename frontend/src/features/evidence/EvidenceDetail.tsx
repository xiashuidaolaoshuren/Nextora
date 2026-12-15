import { Link } from 'react-router-dom'
import { PageHead } from '../../ui/PageHead'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { useCvVersions } from '../cvs/useCvVersions'
import { EvidenceCard } from './EvidenceCard'
import { cvLookup, toEvidenceVm } from './evidenceVm'
import { useEvidenceItem } from './useEvidence'

// One Evidence Item by ID. Opened from a link, for example a citation; a missing or foreign ID shows not-found.
export function EvidenceDetail({ evidenceId }: { evidenceId: string }) {
  const t = useT()
  const item = useEvidenceItem(evidenceId)
  const cvs = useCvVersions()
  return (
    <div className="page">
      <PageHead titleId="evidence.title" descriptionId="evidence.description" />
      <p>
        <Link className="link" to="/evidence">
          {t('evidence.detail.back')}
        </Link>
      </p>
      {item.isError ? <ErrorNotice problem={item.error as ProblemBody} /> : null}
      {item.data ? (
        <EvidenceCard item={toEvidenceVm(item.data, cvLookup(cvs))} onReviewing={() => undefined} />
      ) : null}
    </div>
  )
}
