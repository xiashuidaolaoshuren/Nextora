import { useRef } from 'react'
import { Outlet } from 'react-router-dom'
import { Disclosure } from '../features/workspace/Disclosure'
import { Sidebar } from './Sidebar'

export function AppShell() {
  const mainRef = useRef<HTMLElement>(null)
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
