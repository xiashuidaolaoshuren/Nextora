import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router-dom'
import type { MessageId } from '../i18n/messages'
import { useT } from '../i18n/useT'
import { useWorkspace } from '../features/workspace/useWorkspace'
import type { WorkspaceVm } from '../features/workspace/toWorkspaceVm'
import {
  BriefcaseIcon,
  FileIcon,
  LayersIcon,
  SendIcon,
  UserIcon,
} from '../ui/icons'

function statusText(
  t: ReturnType<typeof useT>,
  vm: WorkspaceVm | undefined,
  isPending: boolean,
): string {
  if (isPending || !vm) {
    return t('shell.status.loading')
  }
  if (vm.storage === 'unknown') {
    return t('shell.status.storageUnknown')
  }
  if (vm.model.kind === 'off') {
    return t('shell.status.localNoModel')
  }
  if (vm.model.provider) {
    return t('shell.status.localModelReady', { provider: vm.model.provider })
  }
  return t('shell.status.localModelReadyGeneric')
}

function NavItem({
  to,
  labelId,
  current,
  icon,
}: {
  to: string
  labelId: MessageId
  current: boolean
  icon: ReactNode
}) {
  const t = useT()
  return (
    <li>
      <Link
        to={to}
        className="nav-item"
        aria-current={current ? 'page' : undefined}
      >
        {icon}
        <span>{t(labelId)}</span>
      </Link>
    </li>
  )
}

export function Sidebar() {
  const t = useT()
  const { pathname } = useLocation()
  const { data, isPending, isError, refetch } = useWorkspace()

  const vm = isError ? undefined : data
  const text = isError ? t('shell.status.unreachable') : statusText(t, vm, isPending)
  const modelOn = vm?.model.kind === 'ready'

  const jobsCurrent = pathname === '/' || pathname.startsWith('/jobs')
  const sectionCurrent = (section: string) => pathname.startsWith(`/${section}`)

  return (
    <aside className="sidebar" aria-label={t('shell.nav.sidebarLabel')}>
      <div className="brand">
        <svg className="brand-mark" viewBox="0 0 28 28" aria-hidden="true">
          <rect width="28" height="28" rx="8" fill="var(--accent)" />
          <path
            d="M8.5 19.5V8.5l11 11V8.5"
            fill="none"
            stroke="var(--surface)"
            strokeWidth="2.2"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </svg>
        <span className="brand-name">{t('shell.brand')}</span>
      </div>
      <nav aria-label={t('shell.nav.mainLabel')}>
        <p className="nav-group">{t('shell.nav.groupWorkflow')}</p>
        <ul className="nav-list">
          <NavItem
            to="/"
            labelId="shell.nav.jobs"
            current={jobsCurrent}
            icon={<BriefcaseIcon />}
          />
          <NavItem
            to="/applications"
            labelId="shell.nav.applications"
            current={sectionCurrent('applications')}
            icon={<SendIcon />}
          />
        </ul>
        <p className="nav-group">{t('shell.nav.groupRecords')}</p>
        <ul className="nav-list">
          <NavItem
            to="/evidence"
            labelId="shell.nav.evidence"
            current={sectionCurrent('evidence')}
            icon={<LayersIcon />}
          />
          <NavItem
            to="/cvs"
            labelId="shell.nav.cvs"
            current={sectionCurrent('cvs')}
            icon={<FileIcon />}
          />
          <NavItem
            to="/profile"
            labelId="shell.nav.profile"
            current={sectionCurrent('profile')}
            icon={<UserIcon />}
          />
        </ul>
      </nav>
      <div className="sidebar-foot">
        <div className="od-row">
          <span className={`model-dot ${modelOn ? 'on' : 'off'}`} aria-hidden="true" />
          <span>{text}</span>
        </div>
        {isError ? (
          <button type="button" className="link" onClick={() => void refetch()}>
            {t('shell.status.retry')}
          </button>
        ) : null}
        <Link
          to="/settings"
          className="nav-item"
          aria-current={sectionCurrent('settings') ? 'page' : undefined}
        >
          <span>{t('shell.nav.settings')}</span>
        </Link>
      </div>
    </aside>
  )
}
