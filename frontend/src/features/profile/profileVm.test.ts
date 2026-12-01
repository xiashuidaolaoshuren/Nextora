import { describe, expect, it } from 'vitest'
import type { components } from '../../api/schema'
import { toProfileVm } from './profileVm'

type Profile = components['schemas']['Profile']

const empty: Profile = {
  graduationDates: [],
  languages: [],
  preferredDistricts: [],
  workModes: [],
  preferredEmploymentTypes: [],
  targetRoles: [],
}

describe('toProfileVm', () => {
  it('splits full-time experience months into years and months and keeps zero distinct from unanswered', () => {
    expect(toProfileVm({ ...empty, fullTimeExperienceMonths: 26 }).experience).toEqual({
      totalMonths: 26,
      years: 2,
      months: 2,
    })
    expect(toProfileVm({ ...empty, fullTimeExperienceMonths: 0 }).experience).toEqual({
      totalMonths: 0,
      years: 0,
      months: 0,
    })
    expect(toProfileVm({ ...empty, fullTimeExperienceMonths: null }).experience).toEqual({
      totalMonths: null,
      years: null,
      months: null,
    })
  })

  it('derives situation a when the profile says permanent resident, unrestricted work, and no employer application', () => {
    const vm = toProfileVm({
      ...empty,
      hongKongPermanentResident: true,
      workPermission: 'yes',
      sponsorshipToStart: false,
    })
    expect(vm.situation).toBe('a')
  })

  it('derives situation c whenever a new employer would need to apply, even when work permission is still unanswered', () => {
    const vm = toProfileVm({
      ...empty,
      hongKongPermanentResident: false,
      sponsorshipToStart: true,
      workPermission: null,
    })
    expect(vm.situation).toBe('c')
  })

  it('does not claim situation c, which says "not a permanent resident", unless residency is answered no', () => {
    expect(toProfileVm({ ...empty, sponsorshipToStart: true }).situation).toBe('other')
    expect(toProfileVm({ ...empty, hongKongPermanentResident: true, sponsorshipToStart: true }).situation).toBe('other')
  })

  it('leaves situation unset when no work-rights fact is answered and reports other when some but not a shortcut match', () => {
    expect(toProfileVm(empty).situation).toBeNull()
    expect(toProfileVm({ ...empty, workPermission: 'no' }).situation).toBe('other')
  })
})
