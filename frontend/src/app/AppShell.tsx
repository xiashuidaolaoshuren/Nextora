import { useEffect, useRef } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { Disclosure } from '../features/workspace/Disclosure'
import { Sidebar } from './Sidebar'

// The list and its sheet are one page: opening or closing the sheet keeps the list's position.
function pageKey(pathname: string): string {
  return pathname.startsWith('/applications') ? '/applications' : pathname
}

export function AppShell() {
  const mainRef = useRef<HTMLElement>(null)
  const { pathname } = useLocation()
  const page = pageKey(pathname)

  useEffect(() => {
    window.scrollTo(0, 0)
  }, [page])

  return (
    <div className="app">
      <Sidebar />
      <main className="main" tabIndex={-1} ref={mainRef}>
        <Disclosure onDismissed={() => mainRef.current?.focus()} />
        <Outlet />
      </main>
    </div>
  )
}
