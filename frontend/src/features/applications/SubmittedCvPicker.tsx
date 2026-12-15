import { useId } from 'react'
import { useT } from '../../i18n/useT'
import { useCvVersions, type CvVersion } from '../cvs/useCvVersions'
import { toCvVm } from '../cvs/cvVm'
import { useApplicationPatch } from './useApplicationPatch'

// Records the CV actually submitted. The default is never selected for the Candidate; an unset value stays unknown.
export function SubmittedCvPicker({
  applicationId,
  submittedCvVersionId,
}: {
  applicationId: string
  submittedCvVersionId: string | null
}) {
  const t = useT()
  const inputId = useId()
  const cvs = useCvVersions()
  const patch = useApplicationPatch(applicationId)
  const list: CvVersion[] = cvs.data ?? []

  return (
    <div className="field">
      <label htmlFor={inputId}>{t('applications.sheet.submittedCv')}</label>
      <select
        id={inputId}
        className="select"
        value={submittedCvVersionId ?? ''}
        disabled={!cvs.isSuccess || patch.isPending}
        onChange={(event) => patch.mutate({ submittedCvVersionId: event.target.value || null })}
      >
        <option value="">{t('applications.cv.picker.unknown')}</option>
        {list.map((cv) => {
          const vm = toCvVm(cv)
          if (vm.kind === 'available') {
            return (
              <option key={vm.id} value={vm.id}>
                {vm.archived
                  ? t('cvs.picker.archived', { name: vm.name })
                  : vm.isDefault
                    ? t('cvs.picker.default', { name: vm.name })
                    : vm.name}
              </option>
            )
          }
          // A pending or deleted CV is shown only when it is the current pin, as a disabled marker.
          if (vm.id === submittedCvVersionId) {
            return (
              <option key={vm.id} value={vm.id} disabled>
                {vm.kind === 'pending' ? t('cvs.pending.title') : t('cvs.deleted.title')}
              </option>
            )
          }
          return null
        })}
      </select>
      <span className="help">{t('cvs.picker.help')}</span>
    </div>
  )
}
