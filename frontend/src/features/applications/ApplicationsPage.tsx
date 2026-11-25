import { PageHead } from '../../ui/PageHead'

export function ApplicationsPage() {
  return (
    <div className="page">
      <PageHead titleId="applications.title" descriptionId="applications.description" />
      <div data-mount="applications" />
    </div>
  )
}
