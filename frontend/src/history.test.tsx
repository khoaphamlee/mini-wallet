import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { setTokens } from './api/session'
import type { Transaction } from './api/transactions'
import { App } from './App'
import { fakeBackend, problem, type Answer } from './testing'

const SENT: Transaction = {
  id: '1',
  referenceCode: 'TX1',
  type: 'TRANSFER',
  status: 'SUCCESS',
  direction: 'OUT',
  amount: 30_000,
  balanceAfter: 70_000,
  counterparty: { phone: '+84907654321', maskedName: 'TRAN T*** BINH' },
  note: 'Ăn trưa',
  failureReason: null,
  createdAt: '2026-12-22T18:05:00Z',
}
const RECEIVED: Transaction = { ...SENT, id: '2', direction: 'IN', amount: 50_000, balanceAfter: 100_000, note: null }
const TOPUP: Transaction = { ...RECEIVED, id: '3', type: 'TOPUP', counterparty: null }

let user: ReturnType<typeof userEvent.setup>

beforeEach(() => {
  user = userEvent.setup()
  vi.stubGlobal('scrollTo', vi.fn())
  setTokens({ accessToken: 'access-1', refreshToken: 'refresh-1' })
})

afterEach(() => {
  cleanup()
  setTokens(null)
})

const page = (content: Transaction[], number = 0, totalPages = 1): Answer => ({
  status: 200,
  body: { content, page: number, size: 20, totalElements: content.length && totalPages * 20, totalPages },
})

/** Opens the history. `answer` gets the query string; all query strings are returned as they are asked for. */
function open(answer: (query: URLSearchParams, attempt: number) => Answer | Promise<Answer>, path = '/history') {
  const queries: string[] = []
  fakeBackend((call) => {
    const [endpoint, query] = call.path.split('?')
    if (endpoint !== '/transactions') return problem(404, 'NOT_FOUND')
    queries.push(query)
    return answer(new URLSearchParams(query), queries.length)
  })
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
  return queries
}

/** The text of every row, with normal spaces instead of the ones that `Intl` puts before ₫. */
const rows = async () => (await screen.findAllByRole('listitem')).map((row) => row.textContent.replace(/\s/g, ' '))

it('shows direction, amount, the other user and Vietnam time', async () => {
  open(() => page([SENT, RECEIVED, TOPUP]))

  const [sent, received, topup] = await rows()
  expect(sent).toBe('Chuyển tới TRAN T*** BINH01:05 23/12/2026Ăn trưa−30.000 ₫Số dư 70.000 ₫')
  expect(received).toBe('Nhận từ TRAN T*** BINH01:05 23/12/2026+50.000 ₫Số dư 100.000 ₫')
  expect(topup).toBe('Nạp tiền01:05 23/12/2026+50.000 ₫Số dư 100.000 ₫')
})

it('marks transactions that moved no money', async () => {
  open(() =>
    page([
      { ...TOPUP, id: '4', status: 'PENDING', balanceAfter: null },
      { ...TOPUP, id: '5', status: 'FAILED', balanceAfter: null, failureReason: 'PAYMENT_EXPIRED' },
    ]),
  )

  const [pending, failed] = await rows()
  expect(pending).toContain('Đang chờ')
  expect(failed).toContain('Thất bại')
  expect(pending + failed).not.toContain('Số dư')
})

it('sends the filters, starts them at the first page, and can clear them', async () => {
  const queries = open((query) => page([SENT], Number(query.get('page')), 3), '/history?page=2')
  await rows()

  await user.selectOptions(screen.getByLabelText('Loại'), 'Chuyển tiền')
  await user.selectOptions(screen.getByLabelText('Trạng thái'), 'Thành công')
  await user.type(screen.getByLabelText('Từ ngày'), '2026-12-01')
  await user.type(screen.getByLabelText('Đến ngày'), '2026-12-31')
  await user.click(screen.getByRole('button', { name: 'Lọc' }))
  await screen.findByText('Trang 1/3')
  expect(queries).toEqual(['page=2', 'type=TRANSFER&status=SUCCESS&from=2026-12-01&to=2026-12-31'])

  await user.click(screen.getByRole('link', { name: 'Trang sau' }))
  await screen.findByText('Trang 2/3')
  expect(queries[2]).toBe('type=TRANSFER&status=SUCCESS&from=2026-12-01&to=2026-12-31&page=1')
  expect(screen.getByLabelText<HTMLSelectElement>('Loại').value).toBe('TRANSFER')

  await user.click(screen.getByRole('link', { name: 'Xóa bộ lọc' }))
  await screen.findByText('Trang 1/3')
  expect(queries[3]).toBe('')
  expect(screen.getByLabelText<HTMLSelectElement>('Loại').value).toBe('')
})

it('offers only the pages that exist', async () => {
  open((query) => page([SENT], Number(query.get('page')), 2))

  await screen.findByText('Trang 1/2')
  expect(screen.queryByRole('link', { name: 'Trang trước' })).toBeNull()

  await user.click(screen.getByRole('link', { name: 'Trang sau' }))
  await screen.findByText('Trang 2/2')
  expect(window.scrollTo).toHaveBeenCalledWith(0, 0)
  expect(screen.queryByRole('link', { name: 'Trang sau' })).toBeNull()

  await user.click(screen.getByRole('link', { name: 'Trang trước' }))
  await screen.findByText('Trang 1/2')
})

it('does not ask the backend when the dates are in the wrong order', async () => {
  const queries = open(() => page([SENT]))
  await rows()

  await user.type(screen.getByLabelText('Từ ngày'), '2026-12-31')
  await user.type(screen.getByLabelText('Đến ngày'), '2026-12-01')
  await user.click(screen.getByRole('button', { name: 'Lọc' }))

  await screen.findByText('Phải từ “Từ ngày” trở đi.')
  expect(queries).toHaveLength(1)
})

it.each([
  ['/history', 'Bạn chưa có giao dịch nào.'],
  ['/history?type=TOPUP', 'Không có giao dịch nào khớp bộ lọc.'],
])('says why the list is empty at %s', async (path, text) => {
  open(() => page([], 0, 0), path)
  await screen.findByText(text)
})

it('can load again after an error', async () => {
  open((_, attempt) => {
    if (attempt === 1) throw new TypeError('Failed to fetch')
    return page([SENT])
  })
  expect((await screen.findByRole('alert')).textContent).toContain('Không kết nối được máy chủ')

  await user.click(screen.getByRole('button', { name: 'Tải lại' }))
  await rows()
  expect(screen.queryByRole('alert')).toBeNull()
})

/** The first page answers last. It must not replace the page that the user asked for afterwards. */
it('ignores an answer that arrives too late', async () => {
  let answerLate: (answer: Answer) => void = () => {}
  open((query) =>
    query.get('type') === 'TOPUP'
      ? new Promise<Answer>((resolve) => {
          answerLate = resolve
        })
      : page([SENT]),
    '/history?type=TOPUP',
  )

  await user.click(await screen.findByRole('link', { name: 'Xóa bộ lọc' }))
  expect((await rows())[0]).toContain('Chuyển tới')

  answerLate(page([TOPUP]))
  await new Promise((resolve) => setTimeout(resolve, 20))
  const list = within(screen.getByRole('region', { name: 'Danh sách giao dịch' }))
  expect(list.queryByText('Nạp tiền')).toBeNull()
})
