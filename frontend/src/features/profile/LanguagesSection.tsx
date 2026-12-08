import { useState } from 'react'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { useProfilePatch, type Profile } from './useProfilePatch'

type LanguageAbility = components['schemas']['LanguageAbility']
type Level = LanguageAbility['level']

const LEVELS: Array<{ value: Level; labelId: MessageId }> = [
  { value: 'none', labelId: 'profile.lang.level.none' },
  { value: 'basic', labelId: 'profile.lang.level.basic' },
  { value: 'conversational', labelId: 'profile.lang.level.conversational' },
  { value: 'proficient', labelId: 'profile.lang.level.proficient' },
  { value: 'fluent', labelId: 'profile.lang.level.fluent' },
]

const FIXED: Array<{ name: string; labelId: MessageId }> = [
  { name: 'Cantonese', labelId: 'profile.lang.cantonese' },
  { name: 'English', labelId: 'profile.lang.english' },
  { name: 'Mandarin', labelId: 'profile.lang.mandarin' },
]

function sameName(a: string, b: string): boolean {
  return a.trim().toLowerCase() === b.trim().toLowerCase()
}

function isFixed(language: string): boolean {
  return FIXED.some((f) => sameName(language, f.name))
}

// Sets one of the three fixed languages in place, keeping the stored spelling and order. A null level removes it.
export function withFixed(list: LanguageAbility[], name: string, level: Level | null): LanguageAbility[] {
  const index = list.findIndex((l) => sameName(l.language, name))
  if (level === null) {
    return list.filter((_, i) => i !== index)
  }
  if (index === -1) {
    return [...list, { language: name, level }]
  }
  return list.map((l, i) => (i === index ? { ...l, level } : l))
}

// The whole list is saved, so each change starts from the newest saved list.
export function LanguagesSection({ profile }: { profile: Profile }) {
  const t = useT()
  const save = useProfilePatch()
  const saved = profile.languages ?? []
  const [draftName, setDraftName] = useState('')
  const [draftLevel, setDraftLevel] = useState('')
  const [rowError, setRowError] = useState<string | null>(null)

  // Every change is awaited one at a time, so each reports its own outcome.
  async function change(edit: (list: LanguageAbility[]) => LanguageAbility[], onDone?: () => void) {
    try {
      await save.mutateAsync((current) => ({ languages: edit(current.languages ?? []) }))
      setRowError(null)
      onDone?.()
    } catch (error) {
      const problem = error as ProblemBody | undefined
      const languageError = problem?.errors?.find((item) => item.field?.startsWith('languages['))
      setRowError(t(fieldErrorMessageId(languageError?.code)))
    }
  }

  function chooseFixed(name: string, value: string) {
    void change((list) => withFixed(list, name, value === '' ? null : (value as Level)))
  }

  // The draft is added only by its own button, so choosing the level first cannot save a half-typed entry.
  async function addOther() {
    const language = draftName.trim()
    if (save.isPending || language === '' || draftLevel === '') {
      return
    }
    const level = draftLevel as Level
    await change(
      (list) => [...list, { language, level }],
      () => {
        // A draft edited while the save was in flight stays as the Candidate typed it.
        setDraftName((current) => (current === language ? '' : current))
        setDraftLevel((current) => (current === level ? '' : current))
      },
    )
  }

  function removeOther(index: number) {
    void change((list) => list.filter((_, i) => i !== index))
  }

  const others = saved
    .map((l, index) => ({ ...l, index }))
    .filter((l) => !isFixed(l.language))

  return (
    <div className="p-rows">
      {FIXED.map((f) => {
        const level = saved.find((l) => sameName(l.language, f.name))?.level ?? ''
        return (
          <div className="p-row" key={f.name}>
            <div className="od-field">
              <span className="p-label">{t(f.labelId)}</span>
            </div>
            <div className="p-control">
              <select
                className="select"
                style={{ maxWidth: 320 }}
                aria-label={t('profile.lang.levelAria', { language: t(f.labelId) })}
                value={level}
                onChange={(event) => chooseFixed(f.name, event.target.value)}
              >
                <option value="">{t('profile.lang.notAnswered')}</option>
                {LEVELS.map((option) => (
                  <option key={option.value} value={option.value}>
                    {t(option.labelId)}
                  </option>
                ))}
              </select>
            </div>
          </div>
        )
      })}
      <div className="p-row">
        <div className="od-field">
          <span className="p-label">{t('profile.lang.others')}</span>
          <span className="p-help">{t('profile.lang.otherHelp')}</span>
        </div>
        <div className="p-control">
          {others.map((o) => (
            <div className="od-row" key={`${o.language}-${o.index}`}>
              <span>
                {t('profile.lang.summary', {
                  name: o.language,
                  level: t(LEVELS.find((l) => l.value === o.level)?.labelId ?? 'profile.lang.notAnswered'),
                })}
              </span>
              <button
                type="button"
                className="btn btn-sm btn-ghost"
                aria-label={t('profile.lang.removeAria', { language: o.language })}
                onClick={() => removeOther(o.index)}
              >
                {t('profile.lang.remove')}
              </button>
            </div>
          ))}
          <div className="od-row">
            <input
              className="input"
              type="text"
              style={{ maxWidth: 200 }}
              aria-label={t('profile.lang.otherAria')}
              value={draftName}
              onChange={(event) => setDraftName(event.target.value)}
            />
            <select
              className="select"
              aria-label={t('profile.lang.otherLevelAria')}
              value={draftLevel}
              onChange={(event) => setDraftLevel(event.target.value)}
            >
              <option value="">{t('profile.lang.notAnswered')}</option>
              {LEVELS.map((option) => (
                <option key={option.value} value={option.value}>
                  {t(option.labelId)}
                </option>
              ))}
            </select>
            <button
              type="button"
              className="btn btn-sm"
              disabled={save.isPending || draftName.trim() === '' || draftLevel === ''}
              onClick={() => void addOther()}
            >
              {t('profile.lang.add')}
            </button>
          </div>
          {rowError ? <span className="field-error">{rowError}</span> : null}
        </div>
      </div>
    </div>
  )
}
