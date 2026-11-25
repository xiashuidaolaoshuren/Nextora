import { PageHead } from '../../ui/PageHead'

export function JobsPage() {
  return (
    <div className="page">
      <PageHead titleId="jobs.title" descriptionId="jobs.description" />
      <div data-mount="jobs" />
    </div>
  )
}
