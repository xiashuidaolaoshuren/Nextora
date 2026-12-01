import { useState } from 'react'
import { useT } from '../../i18n/useT'
import type { components } from '../../api/schema'
import { ChoiceQuestion, type ChoiceOption } from './ChoiceQuestion'
import { saveFailureMessageId } from './saveError'
import { useProfilePatch, type PatchProfileBody } from './useProfilePatch'

type Profile = components['schemas']['Profile']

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

// Sends one question's answer and keeps its own error. A success clears the error.
function useFactSave() {
  const t = useT()
  const save = useProfilePatch()
  const [error, setError] = useState<string | null>(null)
  function send(body: PatchProfileBody) {
    save.mutate(body, {
      onSuccess: () => setError(null),
      onError: (failure) => setError(t(saveFailureMessageId(failure))),
    })
  }
  return { send, error }
}

// Each question saves only the fact it asks about. Its "Not sure" or cleared answer is a null for that fact.
export function ResidencyQuestion({ profile }: { profile: Profile }) {
  const t = useT()
  const { send, error } = useFactSave()
  const selected = profile.hongKongPermanentResident == null ? null : profile.hongKongPermanentResident ? 'yes' : 'no'
  return (
    <ChoiceQuestion
      id="residency"
      label={t('profile.rtw.residency.label')}
      selected={selected}
      options={[
        { value: 'yes', label: t('profile.rtw.residency.yes') },
        { value: 'no', label: t('profile.rtw.residency.no') },
      ]}
      onSelect={(value) => send({ hongKongPermanentResident: value === 'yes' })}
      onClear={() => send({ hongKongPermanentResident: null })}
      error={error}
      unknownHelp={t('profile.rtw.unknownHelp')}
    />
  )
}

export function CanWorkQuestion({ profile }: { profile: Profile }) {
  const t = useT()
  const { send, error } = useFactSave()
  const options: ChoiceOption[] = [
    { value: 'unrestricted', label: t('profile.rtw.canWork.unrestricted') },
    { value: 'restricted', label: t('profile.rtw.canWork.restricted') },
    { value: 'no', label: t('profile.rtw.canWork.no') },
    { value: 'notsure', label: t('profile.rtw.notSure') },
  ]
  return (
    <ChoiceQuestion
      id="canWork"
      label={t('profile.rtw.canWork.label')}
      selected={canWorkValue(profile)}
      options={options}
      onSelect={(value) => send(canWorkPatch(value))}
      error={error}
      unknownHelp={t('profile.rtw.unknownHelp')}
    />
  )
}

export function NeedsVisaQuestion({ profile }: { profile: Profile }) {
  const t = useT()
  const { send, error } = useFactSave()
  const selected = profile.sponsorshipToStart == null ? null : profile.sponsorshipToStart ? 'yes' : 'no'
  return (
    <ChoiceQuestion
      id="needsVisa"
      label={t('profile.rtw.needsVisa.label')}
      selected={selected}
      options={[
        { value: 'no', label: t('profile.rtw.needsVisa.no') },
        { value: 'yes', label: t('profile.rtw.needsVisa.yes') },
        { value: 'notsure', label: t('profile.rtw.notSure') },
      ]}
      onSelect={(value) => send({ sponsorshipToStart: value === 'notsure' ? null : value === 'yes' })}
      error={error}
      unknownHelp={t('profile.rtw.unknownHelp')}
    />
  )
}
