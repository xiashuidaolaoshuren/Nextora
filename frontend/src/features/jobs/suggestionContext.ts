import { createContext, useContext } from 'react'

// The one pending suggestion whose add form is open, shared by the Eligibility rows and the editors.
export interface SuggestionState {
  activeId: string | null
  // Changes on every open, so reopening the same suggestion moves focus to its form again.
  openCount: number
  open: (reviewId: string, opener: HTMLElement) => void
  close: () => void
  cancel: () => void
}

export const SuggestionContext = createContext<SuggestionState | null>(null)

export function useSuggestion(): SuggestionState | null {
  return useContext(SuggestionContext)
}
