import { useState } from 'react'
import { useT } from '../../i18n/useT'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { saveFailureMessageId } from './saveError'
import { useProfilePatch, type PatchProfileBody } from './useProfilePatch'

type Profile = components['schemas']['Profile']

type NoteKey = 'visaStatus' | 'permissionValidUntil' | 'restrictionNotes'

const NOTE_FIELDS: Array<{ key: NoteKey; labelId: MessageId; type: 'text' | 'date' }> = [
  { key: 'visaStatus', labelId: 'profile.notes.visa', type: 'text' },
  { key: 'permissionValidUntil', labelId: 'profile.notes.validUntil', type: 'date' },
  { key: 'restrictionNotes', labelId: 'profile.notes.restrictions', type: 'text' },
]

// Notes are for the Candidate's own reference. No check reads them.
export function PersonalNotes({ profile }: { profile: Profile }) {
  const t = useT()
  const save = useProfilePatch()
  const [values, setValues] = useState<Record<NoteKey, string>>({
    visaStatus: profile.visaStatus ?? '',
    permissionValidUntil: profile.permissionValidUntil ?? '',
    restrictionNotes: profile.restrictionNotes ?? '',
  })

  const [errors, setErrors] = useState<Partial<Record<NoteKey, string>>>({})

  // Each note reports its own outcome. mutateAsync keeps a failure with the note that caused it.
  async function commit(key: NoteKey) {
    const trimmed = values[key].trim()
    const body = { [key]: trimmed === '' ? null : trimmed } as PatchProfileBody
    try {
      await save.mutateAsync(body)
      setErrors((previous) => ({ ...previous, [key]: undefined }))
    } catch (failure) {
      setErrors((previous) => ({ ...previous, [key]: t(saveFailureMessageId(failure)) }))
    }
  }

  return (
    <details className="notes-disc">
      <summary>
        <span>{t('profile.notes.title')}</span> <span className="muted">{t('profile.notes.hint')}</span>
      </summary>
      <div className="p-rows">
        {NOTE_FIELDS.map((field) => (
          <div className="p-row" key={field.key}>
            <div className="od-field">
              <label className="p-label" htmlFor={`pn-${field.key}`}>
                {t(field.labelId)}
              </label>
              <span className="p-help">{t('profile.notes.hint')}</span>
            </div>
            <div className="p-control">
              <input
                id={`pn-${field.key}`}
                className="input"
                type={field.type}
                aria-label={t(field.labelId)}
                value={values[field.key]}
                onChange={(event) => setValues({ ...values, [field.key]: event.target.value })}
                onBlur={() => commit(field.key)}
              />
              {errors[field.key] ? <span className="field-error">{errors[field.key]}</span> : null}
            </div>
          </div>
        ))}
      </div>
    </details>
  )
}
