import { useRef, useState } from 'react'
import { useIntl } from 'react-intl'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { useProfilePatch, type PatchProfileBody } from './useProfilePatch'

type Profile = components['schemas']['Profile']
type GraduationDate = components['schemas']['GraduationDate']
type DegreeLevel = GraduationDate['degreeLevel']
type DegreeStatus = GraduationDate['status']

interface DegreeRow {
  id: string
  degreeLevel: DegreeLevel | null
  status: DegreeStatus | null
  month: string
  year: string
  // Not editable here. A saved day is kept on save and cleared when the month or year changes.
  day: string
}

const LEVELS: Array<{ value: DegreeLevel; labelId: MessageId }> = [
  { value: 'associate', labelId: 'profile.degree.associate' },
  { value: 'bachelor', labelId: 'profile.degree.bachelor' },
  { value: 'master', labelId: 'profile.degree.master' },
  { value: 'doctorate', labelId: 'profile.degree.doctorate' },
]

const MONTHS = Array.from({ length: 12 }, (_, i) => String(i + 1).padStart(2, '0'))
// Matches the server's accepted range, so a saved date is always representable here.
const YEARS = Array.from({ length: 2100 - 1900 + 1 }, (_, i) => String(1900 + i))

// The days that actually exist in the chosen month, including leap years. No month means no day choice yet.
function daysInRow(row: DegreeRow): string[] {
  if (row.month === '' || row.year === '') {
    return []
  }
  const count = new Date(Number(row.year), Number(row.month), 0).getDate()
  return Array.from({ length: count }, (_, i) => String(i + 1))
}

// A row is sent only once it is complete. Incomplete rows stay on screen until they are finished.
function completeOf(row: DegreeRow): GraduationDate | null {
  if (row.degreeLevel == null || row.status == null || row.month === '' || row.year === '') {
    return null
  }
  const base = { degreeLevel: row.degreeLevel, status: row.status, year: Number(row.year), month: Number(row.month) }
  return row.day === '' ? base : { ...base, day: Number(row.day) }
}

function rowsFromProfile(profile: Profile): DegreeRow[] {
  return (profile.graduationDates ?? []).map((d, i) => ({
    id: `saved-${i}`,
    degreeLevel: d.degreeLevel,
    status: d.status,
    month: String(d.month).padStart(2, '0'),
    year: String(d.year),
    day: d.day == null ? '' : String(d.day),
  }))
}

// Completed and expected stay separate: an expected date is stored as expected, never derived.
export function DegreeRows({ profile }: { profile: Profile }) {
  const t = useT()
  const intl = useIntl()
  const save = useProfilePatch()
  const nextId = useRef(0)
  const [rows, setRows] = useState<DegreeRow[]>(() => rowsFromProfile(profile))
  const [rowError, setRowError] = useState<string | null>(null)

  function send(nextRows: DegreeRow[]) {
    const graduationDates = nextRows.map(completeOf).filter((d): d is GraduationDate => d !== null)
    const body: PatchProfileBody = { graduationDates }
    save.mutate(body, {
      onSuccess: () => setRowError(null),
      onError: (error) => {
        const problem = error as ProblemBody | undefined
        const degreeError = problem?.errors?.find((item) => item.field?.startsWith('graduationDates['))
        setRowError(t(fieldErrorMessageId(degreeError?.code)))
      },
    })
  }

  function update(id: string, patch: Partial<DegreeRow>) {
    // A day belongs to one month and year, so changing either one clears it.
    const change = 'month' in patch || 'year' in patch ? { ...patch, day: '' } : patch
    const next = rows.map((row) => (row.id === id ? { ...row, ...change } : row))
    setRows(next)
    const changed = next.find((row) => row.id === id)
    if (changed && completeOf(changed)) {
      send(next)
    }
  }

  function add() {
    nextId.current += 1
    setRows([...rows, { id: `new-${nextId.current}`, degreeLevel: null, status: null, month: '', year: '', day: '' }])
  }

  function remove(id: string) {
    const next = rows.filter((row) => row.id !== id)
    setRows(next)
    send(next)
  }

  return (
    <div className="p-row" id="prow-degrees">
      <div className="od-field">
        <span className="p-label">{t('profile.degree.title')}</span>
        <span className="p-help">{t('profile.degree.help')}</span>
      </div>
      <div className="p-control">
        <div className="deg-list">
          {rows.length === 0 ? <span className="muted small">{t('profile.degree.empty')}</span> : null}
          {rows.map((row) => (
            <div className="deg-row" id={`deg-${row.id}`} key={row.id}>
              <label className="sr-only" htmlFor={`dl-${row.id}`}>
                {t('profile.degree.level')}
              </label>
              <select
                id={`dl-${row.id}`}
                className="select"
                aria-label={t('profile.degree.level')}
                value={row.degreeLevel ?? ''}
                onChange={(event) => update(row.id, { degreeLevel: (event.target.value || null) as DegreeLevel | null })}
              >
                {row.degreeLevel == null ? <option value="">{t('profile.degree.choose')}</option> : null}
                {LEVELS.map((level) => (
                  <option key={level.value} value={level.value}>
                    {t(level.labelId)}
                  </option>
                ))}
              </select>
              <span className="segmented" role="group" aria-label={t('profile.degree.statusGroup')}>
                <button
                  type="button"
                  aria-pressed={row.status === 'completed'}
                  onClick={() => update(row.id, { status: 'completed' })}
                >
                  {t('profile.degree.completed')}
                </button>
                <button
                  type="button"
                  aria-pressed={row.status === 'expected'}
                  onClick={() => update(row.id, { status: 'expected' })}
                >
                  {t('profile.degree.expected')}
                </button>
              </span>
              <select
                className="select"
                aria-label={t('profile.degree.month')}
                value={row.month}
                onChange={(event) => update(row.id, { month: event.target.value })}
              >
                {row.month === '' ? <option value="">{t('profile.degree.month')}</option> : null}
                {MONTHS.map((m, index) => (
                  <option key={m} value={m}>
                    {intl.formatDate(new Date(2000, index, 1), { month: 'long' })}
                  </option>
                ))}
              </select>
              <select
                className="select"
                aria-label={t('profile.degree.year')}
                value={row.year}
                onChange={(event) => update(row.id, { year: event.target.value })}
              >
                {row.year === '' ? <option value="">{t('profile.degree.year')}</option> : null}
                {YEARS.map((y) => (
                  <option key={y} value={y}>
                    {y}
                  </option>
                ))}
              </select>
              {daysInRow(row).length > 0 ? (
                <select
                  className="select"
                  aria-label={t('profile.degree.day')}
                  value={row.day}
                  onChange={(event) => update(row.id, { day: event.target.value })}
                >
                  <option value="">{t('profile.degree.dayNotSet')}</option>
                  {daysInRow(row).map((d) => (
                    <option key={d} value={d}>
                      {d}
                    </option>
                  ))}
                </select>
              ) : null}
              <button type="button" className="btn btn-sm btn-ghost" aria-label={t('profile.degree.removeAria')} onClick={() => remove(row.id)}>
                {t('profile.degree.remove')}
              </button>
            </div>
          ))}
          {rowError ? <span className="field-error">{rowError}</span> : null}
          <div>
            <button type="button" className="btn btn-sm" onClick={add}>
              {t('profile.degree.add')}
            </button>
          </div>
        </div>
      </div>
    </div>
  )
}
