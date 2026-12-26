import { useRef, useState } from 'react'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import type { Job } from './jobVm'
import { ExperienceEditor, GraduationEditor, WorkRightsEditor } from './ConditionEditors'
import { PendingListReviews, type PendingSuggestion } from './PendingListReviews'
import { SuggestionForm } from './SuggestionForm'
import { useJobPatch } from './useJobPatch'

const LANGUAGE_LEVELS = ['basic', 'conversational', 'proficient', 'fluent'] as const
type LanguageLevel = (typeof LANGUAGE_LEVELS)[number]
type LanguageInput = {
  language: string
  level?: LanguageLevel | null
  quotedSentence?: string | null
}

const LANGUAGE_LEVEL_IDS: Record<LanguageLevel, MessageId> = {
  basic: 'job.languageLevel.basic',
  conversational: 'job.languageLevel.conversational',
  proficient: 'job.languageLevel.proficient',
  fluent: 'job.languageLevel.fluent',
}

// The server only returns the levels above; anything else is not sent back.
function asLanguageLevel(value: string | undefined): LanguageLevel | null {
  return (LANGUAGE_LEVELS as readonly string[]).includes(value ?? '') ? (value as LanguageLevel) : null
}

interface RequirementItem {
  id?: string
  text: string
  priority: string
}

function LanguageSuggestion({
  jobId,
  suggestion,
  existing,
}: {
  jobId: string
  suggestion: PendingSuggestion
  existing: LanguageInput[]
}) {
  const t = useT()
  const [name, setName] = useState('')
  const [level, setLevel] = useState<'' | LanguageLevel>('')
  return (
    <SuggestionForm
      jobId={jobId}
      suggestion={suggestion}
      build={(quote) => {
        const language = name.trim()
        if (language === '' || level === '') return t('job.suggestion.incomplete')
        return {
          languageRequirements: [...existing, { language, level, ...(quote ? { quotedSentence: quote } : {}) }],
        }
      }}
    >
      <div className="req-add">
        <input
          className="input"
          type="text"
          aria-label={t('job.languages.language')}
          placeholder={t('job.languages.placeholder')}
          value={name}
          onChange={(event) => setName(event.target.value)}
        />
        <select
          className="select"
          aria-label={t('job.languages.level')}
          value={level}
          onChange={(event) => setLevel(event.target.value as '' | LanguageLevel)}
        >
          <option value="">{t('job.suggestion.choose')}</option>
          {LANGUAGE_LEVELS.map((value) => (
            <option key={value} value={value}>
              {t(LANGUAGE_LEVEL_IDS[value])}
            </option>
          ))}
        </select>
      </div>
    </SuggestionForm>
  )
}

export function RequirementsEditor({ job }: { job: Job }) {
  const t = useT()
  const patch = useJobPatch(job.id)
  const [newText, setNewText] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [formError, setFormError] = useState<ProblemBody | null>(null)
  const [language, setLanguage] = useState('')
  const [level, setLevel] = useState<(typeof LANGUAGE_LEVELS)[number]>('basic')
  const [editingLanguageId, setEditingLanguageId] = useState<string | null>(null)
  const [editLanguage, setEditLanguage] = useState('')
  const [editLevel, setEditLevel] = useState<LanguageLevel>('basic')
  const [languageError, setLanguageError] = useState<string | null>(null)
  const languageReturnFocus = useRef<string | null>(null)

  const requirements = job.requirements ?? []
  const languages = job.languageRequirements ?? []

  function sendRequirements(next: RequirementItem[]) {
    setFormError(null)
    patch.mutate(
      {
        requirements: next.map((r) => (r.id ? { id: r.id, text: r.text, priority: r.priority } : { text: r.text, priority: r.priority })),
      },
      { onError: (e) => setFormError(e as ProblemBody) },
    )
  }

  function addRequirement() {
    const text = newText.trim()
    if (text === '') {
      setError(t(fieldErrorMessageId('BLANK')))
      return
    }
    setError(null)
    setNewText('')
    sendRequirements([...requirements, { text, priority: 'must_have' }])
  }

  function languagePayload(list: typeof languages): LanguageInput[] {
    return list.map((item) => ({
      language: item.language,
      level: asLanguageLevel(item.level),
      ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
    }))
  }

  function sendLanguages(next: LanguageInput[], onSuccess?: () => void) {
    setFormError(null)
    patch.mutate(
      { languageRequirements: next },
      { onSuccess, onError: (error) => setFormError(error as ProblemBody) },
    )
  }

  function addLanguage() {
    const name = language.trim()
    if (name === '') {
      setLanguageError(t(fieldErrorMessageId('BLANK')))
      return
    }
    setLanguageError(null)
    sendLanguages([...languagePayload(languages), { language: name, level }], () => {
      setLanguage('')
      setLevel('basic')
    })
  }

  function startEditLanguage(item: (typeof languages)[number]) {
    setEditingLanguageId(item.id)
    languageReturnFocus.current = null
    setEditLanguage(item.language)
    setEditLevel(asLanguageLevel(item.level) ?? 'basic')
    setLanguageError(null)
    setFormError(null)
  }

  function cancelEditLanguage() {
    languageReturnFocus.current = editingLanguageId
    setEditingLanguageId(null)
    setLanguageError(null)
  }

  function saveLanguage(id: string) {
    const nextLanguage = editLanguage.trim()
    if (nextLanguage === '') {
      setLanguageError(t(fieldErrorMessageId('BLANK')))
      return
    }
    setLanguageError(null)
    const next = languages.map((item) =>
      item.id === id
        ? { language: nextLanguage, level: editLevel }
        : {
            language: item.language,
            level: asLanguageLevel(item.level),
            ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
          },
    )
    sendLanguages(next, () => {
      languageReturnFocus.current = id
      setEditingLanguageId(null)
    })
  }

  function removeLanguage(id: string) {
    setLanguageError(null)
    sendLanguages(
      languages
        .filter((item) => item.id !== id)
        .map((item) => ({
          language: item.language,
          level: asLanguageLevel(item.level),
          ...(item.quotedSentence ? { quotedSentence: item.quotedSentence } : {}),
        })),
    )
  }

  return (
    <section className="card" aria-label={t('job.requirements.title')}>
      <div className="card-head">
        <h2>{t('job.requirements.title')}</h2>
      </div>
      {formError ? (
        <div style={{ padding: 16 }}>
          <ErrorNotice problem={formError} />
        </div>
      ) : null}
      <div style={{ padding: 16, display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 12 }}>
        {requirements.length === 0 ? <p className="muted">{t('job.requirements.empty')}</p> : null}
        <ul className="req-list">
          {requirements.map((r) => (
            <li className="req-item" key={r.id}>
              <span>{r.text}</span>
              <div className="od-cluster">
                <span className="segmented" role="group" aria-label={t('job.requirements.importance', { text: r.text })}>
                  <button
                    type="button"
                    aria-pressed={r.priority === 'must_have'}
                    onClick={() =>
                      sendRequirements(
                        requirements.map((x) => (x.id === r.id ? { ...x, priority: 'must_have' } : x)),
                      )
                    }
                  >
                    {t('job.requirements.mustHave')}
                  </button>
                  <button
                    type="button"
                    aria-pressed={r.priority === 'nice_to_have'}
                    onClick={() =>
                      sendRequirements(
                        requirements.map((x) => (x.id === r.id ? { ...x, priority: 'nice_to_have' } : x)),
                      )
                    }
                  >
                    {t('job.requirements.niceToHave')}
                  </button>
                </span>
                <button
                  type="button"
                  className="icon-btn"
                  aria-label={t('job.requirements.remove', { text: r.text })}
                  onClick={() => sendRequirements(requirements.filter((x) => x.id !== r.id))}
                >
                  <CloseIcon />
                </button>
              </div>
            </li>
          ))}
        </ul>
        <PendingListReviews job={job} field="requirements" />
        <div className="field">
          <div className="req-add">
            <input
              className="input"
              type="text"
              aria-label={t('job.requirements.new')}
              placeholder={t('job.requirements.placeholder')}
              aria-invalid={error ? 'true' : undefined}
              value={newText}
              onChange={(event) => setNewText(event.target.value)}
            />
            <button type="button" className="btn btn-sm" onClick={addRequirement}>
              {t('job.requirements.add')}
            </button>
          </div>
          {error ? <span className="field-error">{error}</span> : null}
        </div>
      </div>

      <div className="card-head">
        <h2>{t('job.languages.title')}</h2>
      </div>
      <div style={{ padding: 16, display: 'grid', gridTemplateColumns: 'minmax(0, 1fr)', gap: 12 }}>
        {languages.length === 0 ? <p className="muted">{t('job.languages.empty')}</p> : null}
        <ul className="req-list">
          {languages.map((item) => {
            const itemLevel = asLanguageLevel(item.level)
            const editing = editingLanguageId === item.id
            return (
              <li className="req-item" key={item.id}>
                {editing ? (
                  <div className="req-add">
                    <input
                      className="input"
                      type="text"
                      aria-label={t('job.languages.editLanguage')}
                      value={editLanguage}
                      onChange={(event) => setEditLanguage(event.target.value)}
                    />
                    <select
                      className="select"
                      aria-label={t('job.languages.editLevel')}
                      value={editLevel}
                      onChange={(event) => setEditLevel(event.target.value as LanguageLevel)}
                    >
                      {LANGUAGE_LEVELS.map((value) => (
                        <option key={value} value={value}>
                          {t(LANGUAGE_LEVEL_IDS[value])}
                        </option>
                      ))}
                    </select>
                    <button
                      type="button"
                      className="btn btn-sm btn-primary"
                      disabled={patch.isPending}
                      onClick={() => saveLanguage(item.id)}
                    >
                      {t('job.languages.save')}
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm"
                      disabled={patch.isPending}
                      onClick={cancelEditLanguage}
                    >
                      {t('job.languages.cancel')}
                    </button>
                  </div>
                ) : (
                  <>
                    <span>
                      {itemLevel
                        ? t('job.languages.summary', {
                            language: item.language,
                            level: t(LANGUAGE_LEVEL_IDS[itemLevel]),
                          })
                        : item.language}
                    </span>
                    <div className="od-cluster">
                      <button
                        type="button"
                        className="btn btn-sm btn-ghost"
                        aria-label={t('job.languages.edit', { language: item.language })}
                        ref={(button) => {
                          if (button && languageReturnFocus.current === item.id) {
                            languageReturnFocus.current = null
                            button.focus()
                          }
                        }}
                        disabled={patch.isPending}
                        onClick={() => startEditLanguage(item)}
                      >
                        {t('job.field.editShort')}
                      </button>
                      <button
                        type="button"
                        className="icon-btn"
                        aria-label={t('job.languages.remove', { language: item.language })}
                        disabled={patch.isPending}
                        onClick={() => removeLanguage(item.id)}
                      >
                        <CloseIcon />
                      </button>
                    </div>
                  </>
                )}
              </li>
            )
          })}
        </ul>
        <PendingListReviews
          job={job}
          field="languageRequirements"
          renderForm={(suggestion) => (
            <LanguageSuggestion
              key={suggestion.itemId}
              jobId={job.id}
              suggestion={suggestion}
              existing={languagePayload(languages)}
            />
          )}
        />
        <div className="req-add">
          <input
            className="input"
            type="text"
            aria-label={t('job.languages.language')}
            aria-invalid={languageError ? 'true' : undefined}
            placeholder={t('job.languages.placeholder')}
            value={language}
            onChange={(event) => setLanguage(event.target.value)}
          />
          <select
            className="select"
            aria-label={t('job.languages.level')}
            value={level}
            onChange={(event) => setLevel(event.target.value as (typeof LANGUAGE_LEVELS)[number])}
          >
            {LANGUAGE_LEVELS.map((value) => (
              <option key={value} value={value}>
                {t(LANGUAGE_LEVEL_IDS[value])}
              </option>
            ))}
          </select>
          <button type="button" className="btn btn-sm" disabled={patch.isPending} onClick={addLanguage}>
            {t('job.languages.add')}
          </button>
        </div>
        {languageError ? <span className="field-error">{languageError}</span> : null}
      </div>
      <WorkRightsEditor job={job} />
      <GraduationEditor job={job} />
      <ExperienceEditor job={job} />
    </section>
  )
}
