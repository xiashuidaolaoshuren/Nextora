import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { ProblemBody } from '../../api/problem'
import { useOpenCvOriginal } from './cvMutations'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function CvOpenOriginal({ cvVersionId, fileName }: { cvVersionId: string; fileName: string }) {
  const t = useT()
  const open = useOpenCvOriginal(cvVersionId, fileName)
  return (
    <>
      <button type="button" className="btn btn-ghost btn-sm" disabled={open.isPending} onClick={() => open.mutate()}>
        {t('cvs.action.open')}
      </button>
      {open.isError ? <ErrorNotice problem={problemOf(open.error)} /> : null}
    </>
  )
}
