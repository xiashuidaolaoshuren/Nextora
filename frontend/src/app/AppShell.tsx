import { Outlet } from 'react-router-dom'
import { Disclosure } from '../features/workspace/Disclosure'
import { Sidebar } from './Sidebar'

export function AppShell() {
  return (
    <div className="app">
      <Sidebar />
      <main className="main" tabIndex={-1}>
        <Disclosure />
        <Outlet />
      </main>
    </div>
  )
}
