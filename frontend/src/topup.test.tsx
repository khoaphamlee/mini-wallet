import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, it } from 'vitest'
import { setTokens } from './api/session'
import { App } from './App'
import { fakeBackend, problem, type Answer, type Call } from './testing'

const PAYMENT_URL = 'http://localhost:8080/mock-gateway/pay/1'

let user: ReturnType<typeof userEvent.setup>
let status: string
let failureReason: string | null
let wallet: { status: string; balance: number }

beforeEach(() => {
  user = userEvent.setup()
  status = 'PENDING'
  failureReason = null
  wallet = { status: 'ACTIVE', balance: 0 }
  setTokens({ accessToken: 'access-1', refreshToken: 'refresh-1' })
})

afterEach(() => {
  cleanup()
  setTokens(null)
})

function created(call: Call): Answer {
  const { amount } = call.body as { amount: number }
  const order = { transactionId: '1', referenceCode: 'TX1', status: 'PENDING', amount, paymentUrl: PAYMENT_URL }
  return { status: 201, body: { ...order, expiresAt: '2026-12-22T18:20:00Z' } }
}

function open(path = '/topup', onTopup: (call: Call, attempt: number) => Answer = created) {
  const topups: Call[] = []
  const calls = fakeBackend((call) => {
    if (call.path === '/users/me') return { status: 200, body: { fullName: 'An', pinSet: false } }
    if (call.path === '/wallets/me') return { status: 200, body: wallet }
    if (call.path === '/transactions/1') {
      const balanceAfter = status === 'SUCCESS' ? 50_000 : null
      return { status: 200, body: { referenceCode: 'TX1', status, failureReason, amount: 50_000, balanceAfter } }
    }
    if (call.path !== '/topups') return problem(404, 'NOT_FOUND')
    topups.push(call)
    return onTopup(call, topups.length)
  })
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
  return { calls, topups }
}

async function submit(amount: string) {
  const input = await screen.findByLabelText('Số tiền (₫)')
  await user.clear(input)
  await user.type(input, amount)
  await user.click(screen.getByRole('button', { name: 'Tiếp tục' }))
}

it.each([
  ['focus', () => fireEvent.focus(window)],
  ['visibilitychange', () => fireEvent(document, new Event('visibilitychange'))],
])('goes from the home page to the payment page and shows the result on %s', async (_, comeBack) => {
  const { calls, topups } = open('/')
  await user.click(await screen.findByRole('link', { name: 'Nạp tiền' }))
  await submit('50.000')

  const link = await screen.findByRole<HTMLAnchorElement>('link', { name: 'Mở trang thanh toán' })
  expect(link.href).toBe(PAYMENT_URL)
  // In the same tab, the tokens in memory would be lost.
  expect(link.target).toBe('_blank')
  screen.getByText('01:20 23/12/2026')
  expect(topups).toHaveLength(1)
  expect(topups[0].body).toEqual({ amount: 50_000 })

  status = 'SUCCESS'
  comeBack()
  await screen.findByText('Nạp tiền thành công')
  screen.getByText('Số dư sau khi nạp')

  const before = calls.length
  comeBack()
  expect(calls).toHaveLength(before)
})

it('can check the result by hand', async () => {
  open()
  await submit('50000')
  await user.click(await screen.findByRole('button', { name: 'Kiểm tra kết quả' }))
  await screen.findByRole('link', { name: 'Mở trang thanh toán' })

  status = 'SUCCESS'
  await user.click(await screen.findByRole('button', { name: 'Kiểm tra kết quả' }))
  await screen.findByText('Nạp tiền thành công')
})

it('says why a payment failed and starts again with a new key', async () => {
  status = 'FAILED'
  failureReason = 'PAYMENT_EXPIRED'
  const { topups } = open()
  await submit('50000')
  expect((await screen.findByRole('alert')).textContent).toBe('Lệnh nạp đã quá hạn thanh toán. Số dư không thay đổi.')

  status = 'PENDING'
  await user.click(screen.getByRole('button', { name: 'Tạo lệnh nạp mới' }))
  await submit('50000')
  await screen.findByRole('link', { name: 'Mở trang thanh toán' })
  // The old key would return the order that has failed.
  expect(topups[1].idempotencyKey).not.toBe(topups[0].idempotencyKey)
})

it('keeps the key after a lost connection and uses a new one for another amount', async () => {
  const { topups } = open('/topup', () => {
    throw new TypeError('Failed to fetch')
  })
  for (const amount of ['50000', '50.000', '60000']) {
    await submit(amount)
    await screen.findByRole('alert')
  }

  const [first, same, changed] = topups.map((call) => call.idempotencyKey)
  expect(first).toMatch(/^[0-9a-f-]{36}$/)
  expect(same).toBe(first)
  expect(changed).not.toBe(first)
})

it.each(['9.999', '50.000.001', '30,5'])('does not accept the amount %s', async (amount) => {
  const { topups } = open()
  await submit(amount)

  await screen.findByText(/^Số tiền chưa hợp lệ/)
  expect(topups).toHaveLength(0)
})

it('offers a locked wallet its history but no top-up', async () => {
  wallet.status = 'LOCKED'
  open('/')

  await screen.findByRole('link', { name: 'Lịch sử giao dịch' })
  expect(screen.queryByRole('link', { name: 'Nạp tiền' })).toBeNull()
})
