import { useT } from '../i18n/useT'
import { problemMessageId, type ProblemBody } from '../api/problem'

export function ErrorNotice({ problem }: { problem: ProblemBody | null }) {
  const t = useT()
  return (
    <div role="alert" className="banner b-unknown">
      <p>{t(problemMessageId(problem))}</p>
    </div>
  )
}
