import type { components } from '../../api/schema'
import { DegreeRows } from './DegreeRows'
import { ExperienceInput } from './ExperienceInput'

type Profile = components['schemas']['Profile']

export function EducationExperienceSection({ profile }: { profile: Profile }) {
  return (
    <div className="p-rows">
      <DegreeRows profile={profile} />
      <ExperienceInput profile={profile} />
    </div>
  )
}
