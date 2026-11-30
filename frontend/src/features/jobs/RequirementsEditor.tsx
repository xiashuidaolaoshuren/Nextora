import { useState } from 'react'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { CloseIcon } from '../../ui/icons'
import type { Job } from './jobVm'
import { useJobPatch } from './useJobPatch'

const LANGUAGE_LEVELS = ['basic', 'conversational', 'proficient', 'fluent'] as const
type LanguageLevel = (typeof LANGUAGE_LEVELS)[number]

// The server only returns the levels above; anything else is not sent back.
function asLanguageLevel(value: string | undefined): LanguageLevel | null {
  return (LANGUAGE_LEVELS as readonly string[]).includes(value ?? '') ? (value as LanguageLevel) : null
}

interface RequirementItem {
  id?: string
  text: string
  priority: string
}

export function RequirementsEditor({ job }: { job: Job }) {
  const t = useT()
  const patch = useJobPatch(job.id)
  const [newText, setNewText] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [formError, setFormError] = useState<ProblemBody | null>(null)
  const [language, setLanguage] = useState('')
  const [level, setLevel] = useState<(typeof LANGUAGE_LEVELS)[number]>('basic')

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

  function addLanguage() {
    const name = language.trim()
    if (name === '') {
      return
    }
    setLanguage('')
    patch.mutate({
      languageRequirements: [
        ...languages.map((l) => ({ language: l.language, level: asLanguageLevel(l.level) })),
        { language: name, level },
      ],
    })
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
      <div style={{ padding: 16, display: 'grid', gap: 12 }}>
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
      <div style={{ padding: 16, display: 'grid', gap: 12 }}>
        {languages.length === 0 ? <p className="muted">{t('job.languages.empty')}</p> : null}
        <ul className="req-list">
          {languages.map((l) => (
            <li className="req-item" key={l.id}>
              <span>{l.language}</span>
            </li>
          ))}
        </ul>
        <div className="req-add">
          <input
            className="input"
            type="text"
            aria-label={t('job.languages.language')}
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
            <option value="basic">{t('job.languageLevel.basic')}</option>
            <option value="conversational">{t('job.languageLevel.conversational')}</option>
            <option value="proficient">{t('job.languageLevel.proficient')}</option>
            <option value="fluent">{t('job.languageLevel.fluent')}</option>
          </select>
          <button type="button" className="btn btn-sm" onClick={addLanguage}>
            {t('job.languages.add')}
          </button>
        </div>
      </div>
    </section>
  )
}
