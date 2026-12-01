import type { ProblemBody } from '../../api/problem'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import { PageHead } from '../../ui/PageHead'
import { EducationExperienceSection } from './EducationExperienceSection'
import { LanguagesSection } from './LanguagesSection'
import { PreferencesSection } from './PreferencesSection'
import { WorkRightsSection } from './WorkRightsSection'
import { useProfile } from './useProfile'

function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

export function ProfilePage() {
  const t = useT()
  const profile = useProfile()

  let body
  if (profile.isPending) {
    body = <p className="muted">{t('profile.loading')}</p>
  } else if (profile.isError || !profile.data) {
    body = <ErrorNotice problem={problemOf(profile.error)} />
  } else {
    body = (
      <>
        <section className="card p-card" aria-labelledby="rtw-h">
          <h2 id="rtw-h">{t('profile.section.workRights.title')}</h2>
          <WorkRightsSection profile={profile.data} />
        </section>
        <section className="card p-card" aria-labelledby="lg-h">
          <h2 id="lg-h">{t('profile.section.languages.title')}</h2>
          <LanguagesSection profile={profile.data} />
        </section>
        <section className="card p-card" aria-labelledby="ed-h">
          <h2 id="ed-h">{t('profile.section.education.title')}</h2>
          <EducationExperienceSection profile={profile.data} />
        </section>
        <section className="card p-card" aria-labelledby="pf-h">
          <h2 id="pf-h">{t('profile.section.preferences.title')}</h2>
          <p className="p-help">{t('profile.pref.helpAll')}</p>
          <PreferencesSection profile={profile.data} />
        </section>
      </>
    )
  }

  return (
    <div className="page centered">
      <PageHead titleId="profile.title" descriptionId="profile.description" />
      {body}
    </div>
  )
}
