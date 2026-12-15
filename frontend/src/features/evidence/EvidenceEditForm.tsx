import { useId, useState } from 'react'
import type { components } from '../../api/schema'
import { useT } from '../../i18n/useT'
import type { MessageId } from '../../i18n/messages'
import { KINDS, KIND_TITLE, type EvidenceKind, type EvidenceVm } from './evidenceVm'

export type EvidenceEdits = components['schemas']['PatchEvidenceRequest']

type Form = {
  kind: EvidenceKind
  title: string
  description: string
  organization: string
  startDate: string
  endDate: string
}

function formFrom(item: EvidenceVm): Form {
  return {
    kind: item.kind,
    title: item.title,
    description: item.description,
    organization: item.organization ?? '',
    startDate: item.startDate ?? '',
    endDate: item.endDate ?? '',
  }
}

// Only fields that differ from the stored Item are sent. A cleared nullable field is sent as null.
export function editsFrom(item: EvidenceVm, form: Form): EvidenceEdits {
  const edits: EvidenceEdits = {}
  if (form.kind !== item.kind) {
    edits.kind = form.kind
  }
  if (form.title.trim() !== item.title) {
    edits.title = form.title.trim()
  }
  if (form.description.trim() !== item.description) {
    edits.description = form.description.trim()
  }
  const organization = form.organization.trim() || null
  if (organization !== item.organization) {
    edits.organization = organization
  }
  const startDate = form.startDate.trim() || null
  if (startDate !== item.startDate) {
    edits.startDate = startDate
  }
  const endDate = form.endDate.trim() || null
  if (endDate !== item.endDate) {
    edits.endDate = endDate
  }
  return edits
}

// Inline edit for one card. It reports only the changed fields; the caller decides what the save means.
export function EvidenceEditForm({
  item,
  submitLabel,
  busy,
  onSubmit,
  onCancel,
}: {
  item: EvidenceVm
  submitLabel: MessageId
  busy: boolean
  onSubmit: (edits: EvidenceEdits) => void
  onCancel: () => void
}) {
  const t = useT()
  const [form, setForm] = useState<Form>(() => formFrom(item))
  const ids = {
    kind: useId(),
    title: useId(),
    description: useId(),
    organization: useId(),
    startDate: useId(),
    endDate: useId(),
  }

  function update(field: keyof Form, value: string) {
    setForm((current) => ({ ...current, [field]: value }))
  }

  return (
    <form
      className="ev-edit"
      onSubmit={(event) => {
        event.preventDefault()
        onSubmit(editsFrom(item, form))
      }}
    >
      <div className="field">
        <label htmlFor={ids.kind}>{t('evidence.field.kind')}</label>
        <select id={ids.kind} className="select" value={form.kind} onChange={(event) => update('kind', event.target.value)}>
          {KINDS.map((kind) => (
            <option key={kind} value={kind}>
              {t(KIND_TITLE[kind])}
            </option>
          ))}
        </select>
      </div>
      <div className="field">
        <label htmlFor={ids.title}>{t('evidence.field.title')}</label>
        <input id={ids.title} className="input" value={form.title} onChange={(event) => update('title', event.target.value)} />
      </div>
      <div className="field">
        <label htmlFor={ids.description}>{t('evidence.field.description')}</label>
        <textarea
          id={ids.description}
          className="textarea"
          value={form.description}
          onChange={(event) => update('description', event.target.value)}
        />
      </div>
      <div className="field">
        <label htmlFor={ids.organization}>{t('evidence.field.organization')}</label>
        <input
          id={ids.organization}
          className="input"
          value={form.organization}
          onChange={(event) => update('organization', event.target.value)}
        />
      </div>
      <div className="field">
        <label htmlFor={ids.startDate}>{t('evidence.field.startDate')}</label>
        <input id={ids.startDate} className="input" value={form.startDate} onChange={(event) => update('startDate', event.target.value)} />
      </div>
      <div className="field">
        <label htmlFor={ids.endDate}>{t('evidence.field.endDate')}</label>
        <input id={ids.endDate} className="input" value={form.endDate} onChange={(event) => update('endDate', event.target.value)} />
        <p className="muted small">{t('evidence.field.dateHelp')}</p>
      </div>
      <div className="ev-actions">
        <button type="submit" className="btn btn-sm btn-primary" disabled={busy}>
          {t(submitLabel)}
        </button>
        <button type="button" className="btn btn-sm" onClick={onCancel}>
          {t('evidence.action.cancel')}
        </button>
      </div>
    </form>
  )
}
