import { useState } from 'react'
import { useT } from '../../i18n/useT'
import type { components } from '../../api/schema'
import { experienceMonthsFromInputs, toProfileVm } from './profileVm'
import { saveFailureMessageId } from './saveError'
import { useProfilePatch } from './useProfilePatch'

type Profile = components['schemas']['Profile']

const WHOLE_NUMBER = /^\d+$/

// Blank is allowed (no answer yet). Anything else must be a whole number within the range.
function inRange(text: string, max: number): boolean {
  const value = text.trim()
  return value === '' || (WHOLE_NUMBER.test(value) && Number(value) <= max)
}

// Years and months are stored as one month count. "I have none" is a real zero, not blank.
export function ExperienceInput({ profile }: { profile: Profile }) {
  const t = useT()
  const save = useProfilePatch()
  const initial = toProfileVm(profile).experience
  const [years, setYears] = useState(initial.years == null ? '' : String(initial.years))
  const [months, setMonths] = useState(initial.months == null ? '' : String(initial.months))
  const [error, setError] = useState<string | null>(null)

  function commit(nextYears: string, nextMonths: string) {
    if (!inRange(nextYears, 60) || !inRange(nextMonths, 11)) {
      setError(t('profile.exp.error'))
      return
    }
    save.mutate(
      { fullTimeExperienceMonths: experienceMonthsFromInputs(nextYears, nextMonths) },
      {
        onSuccess: () => setError(null),
        onError: (failure) => setError(t(saveFailureMessageId(failure))),
      },
    )
  }

  return (
    <div className="p-row" id="prow-exp">
      <div className="od-field">
        <span className="p-label">{t('profile.exp.label')}</span>
      </div>
      <div className="p-control">
        <div className="exp-inputs">
          <label>
            <input
              className="input"
              type="number"
              min="0"
              max="60"
              step="1"
              aria-label={t('profile.exp.yearsAria')}
              value={years}
              onChange={(event) => setYears(event.target.value)}
              onBlur={() => commit(years, months)}
            />
            {t('profile.exp.years')}
          </label>
          <label>
            <input
              className="input"
              type="number"
              min="0"
              max="11"
              step="1"
              aria-label={t('profile.exp.monthsAria')}
              value={months}
              onChange={(event) => setMonths(event.target.value)}
              onBlur={() => commit(years, months)}
            />
            {t('profile.exp.months')}
          </label>
          <button
            type="button"
            className="btn btn-sm"
            onClick={() => {
              setYears('0')
              setMonths('0')
              commit('0', '0')
            }}
          >
            {t('profile.exp.none')}
          </button>
        </div>
        {error ? <span className="field-error">{error}</span> : null}
      </div>
    </div>
  )
}
