import { expect, it } from 'vitest'
import { formatVnd, parseVnd } from './money'

it('formats an amount the Vietnamese way', () => {
  expect(formatVnd(1_234_567).replace(/\s/g, ' ')).toBe('1.234.567 ₫')
})

it.each([
  ['30000', 30_000],
  [' 30.000 ', 30_000],
  ['1 234 567', 1_234_567],
])('reads %j', (text, amount) => {
  expect(parseVnd(text)).toBe(amount)
})

it.each(['', 'abc', '-30000', '30,5', '1.5', '30.00', '3e4', '0x10'])('refuses %j instead of guessing', (text) => {
  expect(parseVnd(text)).toBeNull()
})
