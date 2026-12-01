import type { components } from '../../api/schema'

export type Profile = components['schemas']['Profile']

export type Situation = 'a' | 'b' | 'c' | 'other'

export interface ExperienceVm {
  totalMonths: number | null
  years: number | null
  months: number | null
}

export interface ProfileVm {
  situation: Situation | null
  experience: ExperienceVm
}

// Zero is a real answer ("I have none"); null stays unanswered.
function experienceOf(totalMonths: number | null | undefined): ExperienceVm {
  if (totalMonths == null) {
    return { totalMonths: null, years: null, months: null }
  }
  return {
    totalMonths,
    years: Math.floor(totalMonths / 12),
    months: totalMonths % 12,
  }
}

// Situation shortcuts mirror the server truth table (WorkRightsStatements). Anything else is "other".
function situationOf(profile: Profile): Situation | null {
  const pr = profile.hongKongPermanentResident
  const wp = profile.workPermission
  const sp = profile.sponsorshipToStart
  if (pr === true && wp === 'yes' && sp === false) {
    return 'a'
  }
  if (pr === false && wp === 'yes' && sp === false) {
    return 'b'
  }
  if (pr === false && sp === true) {
    return 'c'
  }
  if (pr == null && wp == null && sp == null) {
    return null
  }
  return 'other'
}

// Blank years and months together mean unanswered (null). Anything typed, even 0, is a known value.
export function experienceMonthsFromInputs(years: string, months: string): number | null {
  if (years.trim() === '' && months.trim() === '') {
    return null
  }
  const y = years.trim() === '' ? 0 : Number(years)
  const m = months.trim() === '' ? 0 : Number(months)
  return y * 12 + m
}

export function toProfileVm(profile: Profile): ProfileVm {
  return {
    situation: situationOf(profile),
    experience: experienceOf(profile.fullTimeExperienceMonths),
  }
}
