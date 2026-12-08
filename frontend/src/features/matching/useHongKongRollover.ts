import { useEffect, useRef } from 'react'
import { todayInHongKong } from '../common/dates'

const DAY_MS = 86_400_000
// A short grace period so the timer never fires on the boundary instant itself.
const GRACE_MS = 1000

// Hong Kong has a fixed UTC+8 offset, so its next midnight is a fixed instant.
function nextHongKongMidnight(now: Date): number {
  const today = todayInHongKong(now)
  const nextDay = new Date(Date.parse(`${today}T00:00:00Z`) + DAY_MS).toISOString().slice(0, 10)
  return Date.parse(`${nextDay}T00:00:00+08:00`)
}

// Calls onRollover after the Hong Kong date moves past the assessment date, so the visible result is refetched.
export function useHongKongRollover(
  assessmentDate: string | undefined,
  onRollover: () => void,
  now: () => Date = () => new Date(),
) {
  const onRolloverRef = useRef(onRollover)
  useEffect(() => {
    onRolloverRef.current = onRollover
  })

  useEffect(() => {
    if (!assessmentDate) {
      return undefined
    }
    let timer: ReturnType<typeof setTimeout> | undefined

    function check() {
      if (todayInHongKong(now()) !== assessmentDate) {
        onRolloverRef.current()
      }
    }

    function schedule() {
      const current = now()
      const delay = nextHongKongMidnight(current) - current.getTime() + GRACE_MS
      timer = setTimeout(() => {
        check()
        schedule()
      }, delay)
    }

    // A tab left in the background can miss the timer, so returning to it also checks the date.
    function onVisibilityChange() {
      if (document.visibilityState !== 'hidden') {
        check()
      }
    }

    schedule()
    document.addEventListener('visibilitychange', onVisibilityChange)
    return () => {
      clearTimeout(timer)
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
  }, [assessmentDate])
}
