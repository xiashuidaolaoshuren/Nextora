import { createContext, useContext, useMemo, useState, type ReactNode } from 'react'

export type JobDraftMode = 'paste' | 'manual'

export interface JobDraft {
  mode: JobDraftMode
  text: string
  url: string
  title: string
  company: string
  district: string
  deadline: string
  workMode: string
}

interface JobDraftState {
  draft: JobDraft
  setDraft: (draft: JobDraft) => void
  clearDraft: () => void
}

export const EMPTY_DRAFT: JobDraft = {
  mode: 'paste',
  text: '',
  url: '',
  title: '',
  company: '',
  district: '',
  deadline: '',
  workMode: '',
}

const JobDraftContext = createContext<JobDraftState | null>(null)

// Holds an unsaved New job draft in memory only, so it survives closing the dialog and
// navigating to an existing Job. It is never written to browser storage and is lost on reload.
export function JobDraftProvider({ children }: { children: ReactNode }) {
  const [draft, setDraft] = useState<JobDraft>(EMPTY_DRAFT)
  const value = useMemo<JobDraftState>(
    () => ({ draft, setDraft, clearDraft: () => setDraft(EMPTY_DRAFT) }),
    [draft],
  )
  return <JobDraftContext.Provider value={value}>{children}</JobDraftContext.Provider>
}

export function useJobDraft(): JobDraftState {
  const state = useContext(JobDraftContext)
  if (!state) {
    throw new Error('useJobDraft must be used inside JobDraftProvider')
  }
  return state
}
