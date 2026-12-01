import { useState } from 'react'
import { useT } from '../../i18n/useT'
import type { MessageId } from '../../i18n/messages'
import type { components } from '../../api/schema'
import { ChoiceQuestion, type ChoiceOption } from './ChoiceQuestion'
import { PersonalNotes } from './PersonalNotes'
import { toProfileVm, type Situation } from './profileVm'
import { useProfilePatch, type PatchProfileBody } from './useProfilePatch'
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

function canWorkValue(profile: Profile): string | null {
  if (profile.workPermission == null) {
    return null
  }
  if (profile.workPermission === 'yes') {
    return 'unrestricted'
  }
  return profile.workPermission === 'yes_with_restrictions' ? 'restricted' : 'no'
}

function canWorkPatch(value: string): PatchProfileBody {
  const workPermission =
    value === 'unrestricted' ? 'yes' : value === 'restricted' ? 'yes_with_restrictions' : value === 'no' ? 'no' : null
  return { workPermission }
}

// Each answer changes only the fact its question asks about. "Not sure" clears that fact to null.
export function WorkRightsSection({ profile }: { profile: Profile }) {
  const t = useT()
  const save = useProfilePatch()
  const statement = useWorkRightsStatement()
  const [pick, setPick] = useState<'d' | null>(null)

  // A local pick (c or "something else") decides which questions show; otherwise the saved facts do.
  const shown: ShownSituation = pick ?? toProfileVm(profile).situation

  const residency = profile.hongKongPermanentResident == null ? null : profile.hongKongPermanentResident ? 'yes' : 'no'
  const canWork = canWorkValue(profile)
  const needsVisa =
    profile.sponsorshipToStart == null ? null : profile.sponsorshipToStart ? 'yes' : 'no'

  function answer(body: PatchProfileBody) {
    save.mutate(body)
  }

  function pickSituation(key: (typeof SITUATION_KEYS)[number]) {
    if (key === 'd') {
      setPick('d')
      return
    }
    setPick(null)
    const statementId = STATEMENT_FOR_SITUATION[key]
    if (statementId) {
      statement.mutate(statementId)
    }
  }

  const canWorkOptions: ChoiceOption[] = [
    { value: 'unrestricted', label: t('profile.rtw.canWork.unrestricted') },
    { value: 'restricted', label: t('profile.rtw.canWork.restricted') },
    { value: 'no', label: t('profile.rtw.canWork.no') },
    { value: 'notsure', label: t('profile.rtw.notSure') },
  ]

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
      </div>
      {shown === 'c' ? (
        <div className="followup">
          <ChoiceQuestion
            id="canWork"
            label={t('profile.rtw.canWork.label')}
            selected={canWork}
            options={canWorkOptions}
            onSelect={(value) => answer(canWorkPatch(value))}
          />
        </div>
      ) : null}
      {shown === 'a' || shown === 'b' || shown === 'c' ? null : (
        <div className="p-rows">
          <ChoiceQuestion
            id="residency"
            label={t('profile.rtw.residency.label')}
            selected={residency}
            options={[
              { value: 'yes', label: t('profile.rtw.residency.yes') },
              { value: 'no', label: t('profile.rtw.residency.no') },
            ]}
            onSelect={(value) => answer({ hongKongPermanentResident: value === 'yes' })}
            onClear={() => answer({ hongKongPermanentResident: null })}
          />
          <ChoiceQuestion
            id="canWork"
            label={t('profile.rtw.canWork.label')}
            selected={canWork}
            options={canWorkOptions}
            onSelect={(value) => answer(canWorkPatch(value))}
          />
          <ChoiceQuestion
            id="needsVisa"
            label={t('profile.rtw.needsVisa.label')}
            selected={needsVisa}
            options={[
              { value: 'no', label: t('profile.rtw.needsVisa.no') },
              { value: 'yes', label: t('profile.rtw.needsVisa.yes') },
              { value: 'notsure', label: t('profile.rtw.notSure') },
            ]}
            onSelect={(value) => answer({ sponsorshipToStart: value === 'notsure' ? null : value === 'yes' })}
          />
        </div>
      )}
      <PersonalNotes profile={profile} />
    </>
  )
}
