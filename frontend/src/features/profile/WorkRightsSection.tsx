import { useState } from 'react'
import { useT } from '../../i18n/useT'
import type { MessageId } from '../../i18n/messages'
import type { components } from '../../api/schema'
import { CanWorkQuestion, NeedsVisaQuestion, ResidencyQuestion } from './WorkFactQuestions'
import { PersonalNotes } from './PersonalNotes'
import { toProfileVm, type Situation } from './profileVm'
import { saveFailureMessageId } from './saveError'
import { useWorkRightsStatement, type StatementId } from './useWorkRightsStatement'

type Profile = components['schemas']['Profile']

// Situation shortcuts post their statement ID. The server applies the facts that statement states.
const STATEMENT_FOR_SITUATION: Partial<Record<Situation, StatementId>> = {
  a: 'hk_permanent_resident',
  b: 'non_resident_with_work_permission',
  c: 'non_resident_needs_sponsorship',
}

type ShownSituation = Situation | 'd' | null

const SITUATION_KEYS = ['a', 'b', 'c', 'd'] as const

// Whole catalog messages per situation, referenced statically so the catalog check can see them.
const SITUATION_COPY: Record<(typeof SITUATION_KEYS)[number], { title: MessageId; sub: MessageId }> = {
  a: { title: 'profile.sit.a.title', sub: 'profile.sit.a.sub' },
  b: { title: 'profile.sit.b.title', sub: 'profile.sit.b.sub' },
  c: { title: 'profile.sit.c.title', sub: 'profile.sit.c.sub' },
  d: { title: 'profile.sit.d.title', sub: 'profile.sit.d.sub' },
}

// The saved summary, one whole message per situation. Situation c also says what the Candidate answered for work now.
function summaryMessageId(profile: Profile, situation: Situation | null): MessageId | null {
  if (situation === 'a') {
    return 'profile.sum.a'
  }
  if (situation === 'b') {
    return 'profile.sum.b'
  }
  if (situation === 'c') {
    const permission = profile.workPermission
    if (permission === 'yes') {
      return 'profile.sum.c.unrestricted'
    }
    if (permission === 'yes_with_restrictions') {
      return 'profile.sum.c.restricted'
    }
    if (permission === 'no') {
      return 'profile.sum.c.no'
    }
    return 'profile.sum.c.notAnswered'
  }
  return null
}

export function WorkRightsSection({ profile }: { profile: Profile }) {
  const t = useT()
  const statement = useWorkRightsStatement()
  const [pick, setPick] = useState<'d' | null>(null)
  const [statementError, setStatementError] = useState<string | null>(null)
  // Choosing c or "something else" opens the choices, so the follow-up or the three questions stay on screen.
  const [editing, setEditing] = useState(false)

  const saved = toProfileVm(profile).situation

  // A local pick (c or "something else") decides which questions show; otherwise the saved facts do.
  const shown: ShownSituation = pick ?? saved

  function pickSituation(key: (typeof SITUATION_KEYS)[number]) {
    if (key === 'd') {
      setPick('d')
      setEditing(true)
      return
    }
    setPick(null)
    if (key === 'c') {
      setEditing(true)
    }
    const statementId = STATEMENT_FOR_SITUATION[key]
    if (statementId) {
      statement.mutate(statementId, {
        onSuccess: () => {
          setStatementError(null)
          // A saved a or b is a complete answer, so the section returns to its summary. A saved c stays open for the follow-up.
          if (key === 'a' || key === 'b') {
            setEditing(false)
          }
        },
        onError: (failure) => setStatementError(t(saveFailureMessageId(failure))),
      })
    }
  }

  const summary = !editing ? summaryMessageId(profile, saved) : null
  if (summary) {
    return (
      <>
        <div className="rtw-sum">
          <div className="sum-text">
            <span className="mini-label">{t('profile.sum.label')}</span>
            <span>{t(summary)}</span>
          </div>
          <button type="button" className="btn btn-sm" onClick={() => setEditing(true)}>
            {t('profile.sum.change')}
          </button>
        </div>
        <PersonalNotes profile={profile} />
      </>
    )
  }

  return (
    <>
      <div className="situations">
        <p className="p-label" id="sit-h">
          {t('profile.sit.heading')}
        </p>
        <div className="od-stack" role="radiogroup" aria-labelledby="sit-h">
          {SITUATION_KEYS.map((key) => (
            <button
              key={key}
              type="button"
              className="situation"
              role="radio"
              aria-checked={shown === key}
              onClick={() => pickSituation(key)}
            >
              <span className="radio" />
              <span className="s-text">
                <span className="s-title">{t(SITUATION_COPY[key].title)}</span>
                <span className="s-sub">{t(SITUATION_COPY[key].sub)}</span>
              </span>
            </button>
          ))}
        </div>
        <p className="p-help">{t('profile.rtw.savedNote')}</p>
        {statementError ? <span className="field-error">{statementError}</span> : null}
      </div>
      {shown === 'c' ? (
        <div className="followup">
          <CanWorkQuestion profile={profile} />
        </div>
      ) : null}
      {shown === 'a' || shown === 'b' || shown === 'c' ? null : (
        <div className="p-rows">
          <ResidencyQuestion profile={profile} />
          <CanWorkQuestion profile={profile} />
          <NeedsVisaQuestion profile={profile} />
        </div>
      )}
      <PersonalNotes profile={profile} />
    </>
  )
}
