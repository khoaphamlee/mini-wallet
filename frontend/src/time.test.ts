import { expect, it } from 'vitest'
import { formatDateTime } from './time'

it('shows Vietnam time on a device in another time zone', () => {
  expect(new Date('2026-12-22T18:05:00Z').getHours()).toBe(13)
  expect(formatDateTime('2026-12-22T18:05:00Z')).toBe('01:05 23/12/2026')
})
