import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { setTokens } from './api/session'
import { App } from './App'
import { fakeBackend, problem, type Answer, type Call } from './testing'

const RECIPIENT = { phone: '+84907654321', maskedName: 'NGUYEN V*** A' }

let user: ReturnType<typeof userEvent.setup>
let account: { pinSet: boolean; status: string; balance: number }

beforeEach(() => {
  user = userEvent.setup()
  account = { pinSet: true, status: 'ACTIVE', balance: 100_000 }
  setTokens({ accessToken: 'access-1', refreshToken: 'refresh-1' })
})

afterEach(() => {
  cleanup()
  setTokens(null)
})

function succeed(call: Call) {
  const { amount, note } = call.body as { amount: number; note: string }
  account.balance -= amount
  const transfer = { id: '1', referenceCode: 'TX1', amount, note, balanceAfter: account.balance, counterparty: RECIPIENT }
  return { status: 201, body: transfer }
}

/** Opens the page. `onTransfer` answers the transfer requests, which are returned as they are made. */
function open(path: string, onTransfer: (call: Call, attempt: number) => Answer = succeed) {
  const transfers: Call[] = []
  const calls = fakeBackend((call) => {
    if (call.path === '/users/me') return { status: 200, body: { fullName: 'An', pinSet: account.pinSet } }
    if (call.path === '/wallets/me') return { status: 200, body: account }
    if (call.path === '/users/me/pin') {
      account.pinSet = true
      return { status: 204 }
    }
    if (call.path.startsWith('/recipients/lookup')) {
      return call.path.endsWith('=0907654321') ? { status: 200, body: RECIPIENT } : problem(404, 'RECIPIENT_NOT_FOUND')
    }
    transfers.push(call)
    return onTransfer(call, transfers.length)
  })
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
  return { calls, transfers }
}

const click = async (name: string | RegExp) => user.click(await screen.findByRole('button', { name }))
const alertText = async () => (await screen.findByRole('alert')).textContent

async function fill(label: string, text: string) {
  const input = await screen.findByLabelText(label)
  await user.clear(input)
  if (text) await user.type(input, text)
}

async function goToConfirmation(amount = '30.000') {
  await fill('Số điện thoại người nhận', '0907654321')
  await click('Tiếp tục')
  await screen.findByRole('heading', { name: 'Chuyển tới NGUYEN V*** A' })
  await fill('Số tiền (₫)', amount)
  await fill('Ghi chú (không bắt buộc)', 'Ăn trưa')
  await click('Tiếp tục')
}

describe('transfer', () => {
  it('goes from the home page to the success page and back to the new balance', async () => {
    const { transfers } = open('/')
    await screen.findByText(/^100\.000/)

    await user.click(await screen.findByRole('link', { name: 'Chuyển tiền' }))
    await goToConfirmation()
    await fill('Mã PIN', '123456')
    await user.dblClick(screen.getByRole('button', { name: /^Chuyển 30\.000/ }))

    await screen.findByText('Chuyển tiền thành công')
    screen.getByText('TX1')
    expect(transfers).toHaveLength(1)
    expect(transfers[0].body).toEqual({ toPhone: '+84907654321', amount: 30_000, note: 'Ăn trưa', pin: '123456' })
    expect(transfers[0].idempotencyKey).toMatch(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/)

    await user.click(screen.getByRole('link', { name: 'Về trang chính' }))
    await screen.findByText(/^70\.000/)
  })

  it.each([
    ['the connection is lost', () => { throw new TypeError('Failed to fetch') }],
    ['the first request is still running', () => problem(409, 'DUPLICATE_REQUEST')],
  ])('can only be retried with the same key when %s', async (_, fail) => {
    const { transfers } = open('/transfer', (call, attempt) => (attempt === 1 ? fail() : succeed(call)))
    await goToConfirmation()
    await fill('Mã PIN', '123456')
    await click(/^Chuyển/)

    expect(await alertText()).toContain('Chưa rõ giao dịch đã thành công hay chưa')
    // Changing the transfer now would create a second one next to the first.
    expect(screen.queryByRole('button', { name: 'Sửa thông tin' })).toBeNull()

    await click('Thử lại')
    await screen.findByText('Chuyển tiền thành công')
    expect(transfers).toHaveLength(2)
    expect(transfers[1].idempotencyKey).toBe(transfers[0].idempotencyKey)
    expect(transfers[1].body).toEqual(transfers[0].body)
  })

  it('keeps the key after a wrong PIN', async () => {
    const { transfers } = open('/transfer', (call, attempt) =>
      attempt === 1 ? problem(403, 'INVALID_PIN') : succeed(call),
    )
    await goToConfirmation()
    await fill('Mã PIN', '111111')
    await click(/^Chuyển/)
    expect(await alertText()).toContain('Mã PIN không đúng')

    await fill('Mã PIN', '123456')
    await click(/^Chuyển/)
    await screen.findByText('Chuyển tiền thành công')
    expect(transfers[1].idempotencyKey).toBe(transfers[0].idempotencyKey)
  })

  it('keeps the key for the same content and uses a new one for other content', async () => {
    const { transfers } = open('/transfer', () => problem(422, 'INSUFFICIENT_BALANCE'))
    await goToConfirmation('200.000')
    await fill('Mã PIN', '123456')
    await click(/^Chuyển/)
    expect(await alertText()).toBe('Số dư không đủ.')

    await click('Sửa thông tin')
    expect((await screen.findByLabelText<HTMLInputElement>('Số tiền (₫)')).value).toBe('200000')
    await click('Tiếp tục')
    await fill('Mã PIN', '123456')
    await click(/^Chuyển/)
    await alertText()

    await click('Sửa thông tin')
    await fill('Số tiền (₫)', '50000')
    await click('Tiếp tục')
    await fill('Mã PIN', '123456')
    await click(/^Chuyển/)
    await alertText()

    const [first, same, changed] = transfers.map((call) => call.idempotencyKey)
    expect(same).toBe(first)
    expect(changed).not.toBe(first)
  })

  it.each(['999', '20.000.001', '30,5'])('does not accept the amount %s', async (amount) => {
    open('/transfer')
    await goToConfirmation(amount)

    await screen.findByText(/^Số tiền chưa hợp lệ/)
    expect(screen.queryByLabelText('Mã PIN')).toBeNull()
  })

  it('stops at an unknown phone number', async () => {
    open('/transfer')
    await fill('Số điện thoại người nhận', '0900000000')
    await click('Tiếp tục')

    expect(await alertText()).toBe('Không tìm thấy ví của số điện thoại này.')
  })
})

describe('home', () => {
  it('shows a locked wallet and offers no transfer', async () => {
    account.status = 'LOCKED'
    open('/')

    await screen.findByText('Trạng thái: Đang bị khóa')
    await screen.findByRole('link', { name: 'Đổi mã PIN' })
    expect(screen.queryByRole('link', { name: 'Chuyển tiền' })).toBeNull()
  })

  it('asks for a PIN before the first transfer', async () => {
    account.pinSet = false
    const { calls } = open('/')
    await user.click(await screen.findByRole('link', { name: 'Đặt mã PIN để chuyển tiền' }))

    await fill('Mã PIN mới', '123456')
    await fill('Nhập lại mã PIN mới', '123457')
    await click('Lưu mã PIN')
    await screen.findByText('Hai mã PIN không giống nhau.')
    expect(calls.filter((call) => call.path === '/users/me/pin')).toHaveLength(0)

    await fill('Nhập lại mã PIN mới', '123456')
    await click('Lưu mã PIN')
    await screen.findByRole('link', { name: 'Chuyển tiền' })
    expect(calls.find((call) => call.path === '/users/me/pin')?.body).toEqual({ currentPin: null, newPin: '123456' })
  })

  it('needs the current PIN to change it', async () => {
    const { calls } = open('/pin')
    await fill('Mã PIN hiện tại', '123456')
    await fill('Mã PIN mới', '654321')
    await fill('Nhập lại mã PIN mới', '654321')
    await click('Lưu mã PIN')

    await screen.findByRole('link', { name: 'Chuyển tiền' })
    expect(calls.find((call) => call.path === '/users/me/pin')?.body).toEqual({
      currentPin: '123456',
      newPin: '654321',
    })
  })
})
