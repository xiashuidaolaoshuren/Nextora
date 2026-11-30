import { expect, test } from 'vitest'

// Temporary: proves the required checks block a merge. Not merged.
test('ci gate check', () => {
  expect(1).toBe(2)
})
