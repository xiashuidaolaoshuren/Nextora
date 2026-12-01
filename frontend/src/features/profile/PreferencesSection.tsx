import { useState } from 'react'
import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { components } from '../../api/schema'
import type { MessageId } from '../../i18n/messages'
import { useT } from '../../i18n/useT'
import { useProfilePatch, type PatchProfileInput } from './useProfilePatch'

type Profile = components['schemas']['Profile']
type DesiredLevel = NonNullable<Profile['desiredLevel']>
type WorkMode = NonNullable<Profile['workModes']>[number]
type EmploymentType = NonNullable<Profile['preferredEmploymentTypes']>[number]

type RowKey = 'desiredLevel' | 'workModes' | 'employmentTypes' | 'districts' | 'targetRoles' | 'salary'

// Preferences are shown for information. None of them count for or against a job.
const DESIRED_LEVELS: Array<{ value: DesiredLevel; labelId: MessageId }> = [
  { value: 'entry', labelId: 'job.enum.experienceLevel.entry' },
  { value: 'junior', labelId: 'job.enum.experienceLevel.junior' },
  { value: 'mid', labelId: 'job.enum.experienceLevel.mid' },
  { value: 'senior', labelId: 'job.enum.experienceLevel.senior' },
  { value: 'lead', labelId: 'job.enum.experienceLevel.lead' },
]

const WORK_MODES: Array<{ value: WorkMode; labelId: MessageId }> = [
  { value: 'onsite', labelId: 'job.enum.workMode.onsite' },
  { value: 'hybrid', labelId: 'job.enum.workMode.hybrid' },
  { value: 'remote', labelId: 'job.enum.workMode.remote' },
]

const EMPLOYMENT_TYPES: Array<{ value: EmploymentType; labelId: MessageId }> = [
  { value: 'full_time', labelId: 'job.enum.employmentType.fullTime' },
  { value: 'part_time', labelId: 'job.enum.employmentType.partTime' },
  { value: 'contract', labelId: 'job.enum.employmentType.contract' },
  { value: 'temporary', labelId: 'job.enum.employmentType.temporary' },
  { value: 'internship', labelId: 'job.enum.employmentType.internship' },
]

// Proper names of Hong Kong districts, stored as given.
const DISTRICTS = [
  'Central',
  'Admiralty',
  'Wan Chai',
  'Causeway Bay',
  'Quarry Bay',
  'Tsim Sha Tsui',
  'Mong Kok',
  'Kwun Tong',
  'Sha Tin',
  'Tsuen Wan',
  'Kwai Chung',
  'Cyberport',
]

function toggled<T>(list: T[], value: T): T[] {
  return list.includes(value) ? list.filter((item) => item !== value) : [...list, value]
}

export function PreferencesSection({ profile }: { profile: Profile }) {
  const t = useT()
  const save = useProfilePatch()
  const [role, setRole] = useState('')
  const [salary, setSalary] = useState(profile.salaryFloorHkdMonthly == null ? '' : String(profile.salaryFloorHkdMonthly))
  const [rowErrors, setRowErrors] = useState<Partial<Record<RowKey, string>>>({})

  const districts = profile.preferredDistricts ?? []
  const roles = profile.targetRoles ?? []
  const workModes = profile.workModes ?? []
  const employmentTypes = profile.preferredEmploymentTypes ?? []

  // Each row reports its own outcome, so mutateAsync is used and a failure stays with the row that caused it.
  async function send(row: RowKey, input: PatchProfileInput) {
    try {
      await save.mutateAsync(input)
      setRowErrors((previous) => ({ ...previous, [row]: undefined }))
    } catch (failure) {
      const problem = failure as ProblemBody | undefined
      const code = problem?.errors?.[0]?.code
      const message = code === 'LESS_THAN_MIN' ? t('profile.error.lessThanMin') : t(fieldErrorMessageId(code))
      setRowErrors((previous) => ({ ...previous, [row]: message }))
    }
  }

  function addRole() {
    const trimmed = role.trim()
    setRole('')
    if (trimmed === '' || roles.some((r) => r.toLowerCase() === trimmed.toLowerCase())) {
      return
    }
    void send('targetRoles', (current) => ({ targetRoles: [...(current.targetRoles ?? []), trimmed] }))
  }

  function rowError(row: RowKey) {
    const message = rowErrors[row]
    return message ? <span className="field-error">{message}</span> : null
  }

  return (
    <div className="p-rows">
      <div className="p-row" id="prow-desiredLevel">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.desiredLevel')}</span>
          <span className="p-help">{t('profile.pref.desiredHelp')}</span>
        </div>
        <div className="p-control">
          <div className="choice-row" role="group" aria-label={t('profile.pref.desiredLevel')}>
            {DESIRED_LEVELS.map((level) => (
              <button
                key={level.value}
                type="button"
                className="choice"
                aria-pressed={profile.desiredLevel === level.value}
                onClick={() =>
                  void send('desiredLevel', {
                    desiredLevel: profile.desiredLevel === level.value ? null : level.value,
                  })
                }
              >
                {t(level.labelId)}
              </button>
            ))}
          </div>
          {rowError('desiredLevel')}
        </div>
      </div>

      <div className="p-row" id="prow-workModes">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.workModes')}</span>
        </div>
        <div className="p-control">
          <div className="choice-row" role="group" aria-label={t('profile.pref.workModes')}>
            {WORK_MODES.map((mode) => (
              <button
                key={mode.value}
                type="button"
                className="choice"
                aria-pressed={workModes.includes(mode.value)}
                onClick={() => void send('workModes', (current) => ({ workModes: toggled(current.workModes ?? [], mode.value) }))}
              >
                {t(mode.labelId)}
              </button>
            ))}
          </div>
          {rowError('workModes')}
        </div>
      </div>

      <div className="p-row" id="prow-employmentTypes">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.employmentTypes')}</span>
        </div>
        <div className="p-control">
          <div className="choice-row" role="group" aria-label={t('profile.pref.employmentTypes')}>
            {EMPLOYMENT_TYPES.map((type) => (
              <button
                key={type.value}
                type="button"
                className="choice"
                aria-pressed={employmentTypes.includes(type.value)}
                onClick={() =>
                  void send('employmentTypes', (current) => ({
                    preferredEmploymentTypes: toggled(current.preferredEmploymentTypes ?? [], type.value),
                  }))
                }
              >
                {t(type.labelId)}
              </button>
            ))}
          </div>
          {rowError('employmentTypes')}
        </div>
      </div>

      <div className="p-row" id="prow-districts">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.districts')}</span>
        </div>
        <div className="p-control">
          <div className="choice-row">
            {districts.length === 0 ? <span className="muted small">{t('profile.pref.none')}</span> : null}
            {districts.map((district) => (
              <span className="chip-x" key={district}>
                {district}
                <button
                  type="button"
                  aria-label={t('profile.pref.removeAria', { item: district })}
                  onClick={() =>
                    void send('districts', (current) => ({
                      preferredDistricts: (current.preferredDistricts ?? []).filter((d) => d !== district),
                    }))
                  }
                >
                  {t('profile.pref.remove')}
                </button>
              </span>
            ))}
          </div>
          <label className="sr-only" htmlFor="pf-district-add">
            {t('profile.pref.addDistrict')}
          </label>
          <select
            id="pf-district-add"
            className="select"
            style={{ maxWidth: 260 }}
            aria-label={t('profile.pref.addDistrict')}
            value=""
            onChange={(event) => {
              if (event.target.value !== '') {
                const added = event.target.value
                void send('districts', (current) => ({ preferredDistricts: [...(current.preferredDistricts ?? []), added] }))
              }
            }}
          >
            <option value="">{t('profile.pref.addDistrictPlaceholder')}</option>
            {DISTRICTS.filter((d) => !districts.includes(d)).map((d) => (
              <option key={d} value={d}>
                {d}
              </option>
            ))}
          </select>
          {rowError('districts')}
        </div>
      </div>

      <div className="p-row" id="prow-targetRoles">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.targetRoles')}</span>
        </div>
        <div className="p-control">
          <div className="choice-row">
            {roles.length === 0 ? <span className="muted small">{t('profile.pref.none')}</span> : null}
            {roles.map((r) => (
              <span className="chip-x" key={r}>
                {r}
                <button
                  type="button"
                  aria-label={t('profile.pref.removeAria', { item: r })}
                  onClick={() =>
                    void send('targetRoles', (current) => ({ targetRoles: (current.targetRoles ?? []).filter((x) => x !== r) }))
                  }
                >
                  {t('profile.pref.remove')}
                </button>
              </span>
            ))}
          </div>
          <div className="od-row">
            <input
              id="pf-role"
              className="input"
              type="text"
              style={{ maxWidth: 260 }}
              aria-label={t('profile.pref.addRole')}
              placeholder={t('profile.pref.rolePlaceholder')}
              value={role}
              onChange={(event) => setRole(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') {
                  event.preventDefault()
                  addRole()
                }
              }}
            />
            <button type="button" className="btn btn-sm" onClick={addRole}>
              {t('profile.pref.add')}
            </button>
          </div>
          {rowError('targetRoles')}
        </div>
      </div>

      <div className="p-row" id="prow-salary">
        <div className="od-field">
          <span className="p-label">{t('profile.pref.salary')}</span>
          <span className="p-help">{t('profile.pref.salaryHelp')}</span>
        </div>
        <div className="p-control">
          <input
            id="pf-salary"
            className="input"
            type="number"
            min="0"
            step="500"
            style={{ maxWidth: 200 }}
            aria-label={t('profile.pref.salaryAria')}
            value={salary}
            onChange={(event) => setSalary(event.target.value)}
            onBlur={() =>
              void send('salary', { salaryFloorHkdMonthly: salary.trim() === '' ? null : Number(salary) })
            }
          />
          {rowError('salary')}
        </div>
      </div>
    </div>
  )
}
