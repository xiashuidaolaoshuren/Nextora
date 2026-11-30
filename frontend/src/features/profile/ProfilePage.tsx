import { PageHead } from '../../ui/PageHead'

export function ProfilePage() {
  return (
    <div className="page">
      <PageHead titleId="profile.title" descriptionId="profile.description" />
      <div data-mount="profile" />
    </div>
  )
}
