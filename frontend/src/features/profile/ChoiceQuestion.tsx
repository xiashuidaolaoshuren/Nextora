import { useRef } from 'react'
import { useT } from '../../i18n/useT'

export interface ChoiceOption {
  value: string
  label: string
}

// One answer per question. Option values are local keys; the parent maps them to API fields.
// When onClear is given and an answer is selected, a Clear answer button returns the question to unanswered.
export function ChoiceQuestion({
  id,
  label,
  options,
  selected,
  onSelect,
  onClear,
  error,
  unknownHelp,
}: {
  id: string
  label: string
  options: ChoiceOption[]
  selected: string | null
  onSelect: (value: string) => void
  onClear?: () => void
  error?: string | null
  unknownHelp?: string
}) {
  const t = useT()
  const labelId = `${id}-label`
  const groupRef = useRef<HTMLDivElement>(null)
  return (
    <div className="p-row stack" id={`pq-${id}`}>
      <span className="p-label" id={labelId}>
        {label}
      </span>
      <div className="p-control">
        <div className="choice-row" role="group" aria-labelledby={labelId} ref={groupRef}>
          {options.map((option) => (
            <button
              key={option.value}
              type="button"
              className="choice"
              aria-pressed={selected === option.value}
              onClick={() => onSelect(option.value)}
            >
              {option.label}
            </button>
          ))}
          {onClear && selected !== null ? (
            <button
              type="button"
              className="choice"
              onClick={() => {
                onClear()
                groupRef.current?.querySelector('button')?.focus()
              }}
            >
              {t('profile.rtw.clear')}
            </button>
          ) : null}
        </div>
        {selected === null && unknownHelp ? <span className="p-help">{unknownHelp}</span> : null}
        {error ? <span className="field-error">{error}</span> : null}
      </div>
    </div>
  )
}
