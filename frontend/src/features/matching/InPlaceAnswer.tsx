import { useState } from 'react'
import { Link } from 'react-router-dom'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { saveFailureMessageId } from '../profile/saveError'
import { CanWorkQuestion, NeedsVisaQuestion, ResidencyQuestion } from '../profile/WorkFactQuestions'
import { withFixed } from '../profile/LanguagesSection'
import { ExperienceInput } from '../profile/ExperienceInput'
import { useProfile } from '../profile/useProfile'
import { useProfilePatch } from '../profile/useProfilePatch'
import type { AnswerVm, FixedLanguage } from './matchVm'

type Level = components['schemas']['LanguageAbility']['level']

const LEVEL_OPTIONS: Array<{ value: Level; labelId: MessageId }> = [
  { value: 'none', labelId: 'profile.lang.level.none' },
  { value: 'basic', labelId: 'profile.lang.level.basic' },
  { value: 'conversational', labelId: 'profile.lang.level.conversational' },
  { value: 'proficient', labelId: 'profile.lang.level.proficient' },
  { value: 'fluent', labelId: 'profile.lang.level.fluent' },
]

// Answers the missing Profile fact behind an Unknown, using the same Profile controls and save path.
// A saved answer refreshes every assessment through the shared Profile mutation.
export function InPlaceAnswer({ answer }: { answer: AnswerVm }) {
  const profile = useProfile()
  if (!profile.data) {
    return null
  }
  switch (answer.kind) {
    case 'residency':
      return (
        <div className="inplace">
          <ResidencyQuestion profile={profile.data} />
        </div>
      )
    case 'canWork':
      return (
        <div className="inplace">
          <CanWorkQuestion profile={profile.data} />
        </div>
      )
    case 'needsVisa':
      return (
        <div className="inplace">
          <NeedsVisaQuestion profile={profile.data} />
        </div>
      )
    case 'experience':
      return (
        <div className="inplace">
          <ExperienceInput profile={profile.data} />
        </div>
      )
    case 'language':
      return <LanguageAnswer language={answer.language} />
    case 'degreesLink':
      return <DegreesLink />

    default:
      return null
  }
}

// Graduation dates have more fields than an in-place control should carry, so this links to the Profile section.
function DegreesLink() {
  const t = useT()
  return (
    <p className="inplace">
      <Link to="/profile#degrees">{t('match.answer.degrees')}</Link>
    </p>
  )
}

function LanguageAnswer({ language }: { language: FixedLanguage }) {
  const t = useT()
  const profile = useProfile()
  const save = useProfilePatch()
  const [error, setError] = useState<string | null>(null)
  const saved = profile.data?.languages ?? []
  const current = saved.find((item) => item.language.trim().toLowerCase() === language.toLowerCase())?.level ?? ''

  function choose(value: string) {
    // The newest saved list is read when the save runs, so this change never overwrites another language.
    save.mutate(
      (latest) => ({
        languages: withFixed(latest.languages ?? [], language, value === '' ? null : (value as Level)),
      }),
      {
        onSuccess: () => setError(null),
        onError: (failure) => setError(t(saveFailureMessageId(failure))),
      },
    )
  }

  return (
    <div className="inplace">
      <span className="lbl">{t('match.answer.language.label', { language })}</span>
      <select
        className="select"
        aria-label={t('match.answer.language.aria', { language })}
        value={current}
        onChange={(event) => choose(event.target.value)}
      >
        <option value="">{t('profile.lang.notAnswered')}</option>
        {LEVEL_OPTIONS.map((option) => (
          <option key={option.value} value={option.value}>
            {t(option.labelId)}
          </option>
        ))}
      </select>
      {error ? <span className="field-error">{error}</span> : null}
    </div>
  )
}
