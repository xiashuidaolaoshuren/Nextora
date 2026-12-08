import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useHongKongRollover } from './useHongKongRollover'

// 15:59:59 UTC on 20 Nov is 23:59:59 in Hong Kong; the next Hong Kong midnight is 16:00:00 UTC.
const BEFORE_MIDNIGHT = new Date('2026-11-20T15:59:59Z')

describe('useHongKongRollover', () => {
  beforeEach(() => {
    vi.useFakeTimers({ now: BEFORE_MIDNIGHT })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('does not refresh at the instant of Hong Kong midnight, and refreshes just after it', () => {
    const onRollover = vi.fn()
    renderHook(() => useHongKongRollover('2026-11-20', onRollover))

    act(() => {
      vi.advanceTimersByTime(1000)
    })
    expect(onRollover).not.toHaveBeenCalled()

    act(() => {
      vi.advanceTimersByTime(1000)
    })
    expect(onRollover).toHaveBeenCalledTimes(1)
  })

  it('refreshes when the tab is shown again after the Hong Kong date has changed', () => {
    const onRollover = vi.fn()
    renderHook(() => useHongKongRollover('2026-11-20', onRollover, () => new Date('2026-11-21T01:00:00Z')))

    act(() => {
      document.dispatchEvent(new Event('visibilitychange'))
    })
    expect(onRollover).toHaveBeenCalledTimes(1)
  })

  it('does not refresh when the tab is shown again on the same Hong Kong day', () => {
    const onRollover = vi.fn()
    renderHook(() => useHongKongRollover('2026-11-20', onRollover, () => new Date('2026-11-20T10:00:00Z')))

    act(() => {
      document.dispatchEvent(new Event('visibilitychange'))
    })
    expect(onRollover).not.toHaveBeenCalled()
  })
})
