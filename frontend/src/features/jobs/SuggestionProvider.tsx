import { useRef, useState, type ReactNode } from 'react'
import { SuggestionContext } from './suggestionContext'

export function SuggestionProvider({ children }: { children: ReactNode }) {
  const [active, setActive] = useState<{ id: string | null; count: number }>({ id: null, count: 0 })
  const opener = useRef<HTMLElement | null>(null)
  const close = () => setActive((current) => ({ ...current, id: null }))
  return (
    <SuggestionContext.Provider
      value={{
        activeId: active.id,
        openCount: active.count,
        open: (id, element) => {
          opener.current = element
          setActive((current) => ({ id, count: current.count + 1 }))
        },
        close,
        cancel: () => {
          close()
          opener.current?.focus()
        },
      }}
    >
      {children}
    </SuggestionContext.Provider>
  )
}
