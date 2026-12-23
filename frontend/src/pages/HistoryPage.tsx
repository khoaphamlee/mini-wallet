import { useCallback, useId, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { getTransactions, type Transaction } from '../api/transactions'
import { formatVnd } from '../money'
import { formatDateTime } from '../time'
import { ErrorAlert } from './ErrorAlert'
import { TextField } from './TextField'
import { useLoad } from './useLoad'

const FILTERS = ['type', 'status', 'from', 'to']

/**
 * The user's transactions, newest first (US-10). Filters and page are kept in the address, with the same
 * names as in the API, so the browser's Back button returns to the previous page of the list.
 */
export function HistoryPage() {
  const [params, setParams] = useSearchParams()
  const query = params.toString()
  const { data, error, loading, reload } = useLoad(useCallback(() => getTransactions(query), [query]))
  const filtered = FILTERS.some((name) => params.has(name))

  function pageLink(page: number, label: string) {
    const target = new URLSearchParams(params)
    target.set('page', String(page))
    return (
      <Link to={`?${target}`} onClick={() => window.scrollTo(0, 0)}>
        {label}
      </Link>
    )
  }

  return (
    <main className="card">
      <h1>Lịch sử giao dịch</h1>
      {/* The key resets the inputs when the address changes, e.g. with the Back button. */}
      <Filters key={query} params={params} onApply={setParams} />
      {filtered && (
        <p className="switch">
          <Link to="/history">Xóa bộ lọc</Link>
        </p>
      )}

      <section aria-label="Danh sách giao dịch" aria-busy={loading}>
        <ErrorAlert error={error} />
        {error !== null && (
          <button type="button" className="secondary" disabled={loading} onClick={reload}>
            Tải lại
          </button>
        )}
        {!data && error === null && <p className="hint">Đang tải…</p>}
        {data?.totalElements === 0 && (
          <p className="notice">{filtered ? 'Không có giao dịch nào khớp bộ lọc.' : 'Bạn chưa có giao dịch nào.'}</p>
        )}
        {data && data.totalElements > 0 && (
          <>
            <ul className="history">
              {data.content.map((transaction) => (
                <Row key={transaction.id} transaction={transaction} />
              ))}
            </ul>
            <nav className="pages" aria-label="Phân trang">
              {data.page > 0 && pageLink(Math.min(data.page, data.totalPages) - 1, 'Trang trước')}
              <span className="hint">
                Trang {data.page + 1}/{data.totalPages}
              </span>
              {data.page + 1 < data.totalPages && pageLink(data.page + 1, 'Trang sau')}
            </nav>
          </>
        )}
      </section>

      <p className="switch">
        <Link to="/">Về trang chính</Link>
      </p>
    </main>
  )
}

type FiltersProps = { params: URLSearchParams; onApply: (params: Record<string, string>) => void }

function Filters({ params, onApply }: FiltersProps) {
  const [wrongOrder, setWrongOrder] = useState(false)

  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const chosen: Record<string, string> = {}
    for (const name of FILTERS) {
      const value = String(form.get(name))
      if (value) chosen[name] = value
    }
    // Both are yyyy-mm-dd, so comparing them as text compares the dates.
    const invalid = Boolean(chosen.from && chosen.to && chosen.from > chosen.to)
    setWrongOrder(invalid)
    // Without `page`: other filters start again at the first page.
    if (!invalid) onApply(chosen)
  }

  return (
    <form className="filters" onSubmit={onSubmit}>
      <SelectField label="Loại" name="type" defaultValue={params.get('type') ?? ''}>
        <option value="">Tất cả</option>
        <option value="TOPUP">Nạp tiền</option>
        <option value="TRANSFER">Chuyển tiền</option>
      </SelectField>
      <SelectField label="Trạng thái" name="status" defaultValue={params.get('status') ?? ''}>
        <option value="">Tất cả</option>
        <option value="SUCCESS">Thành công</option>
        <option value="PENDING">Đang chờ</option>
        <option value="FAILED">Thất bại</option>
      </SelectField>
      <TextField label="Từ ngày" name="from" type="date" defaultValue={params.get('from') ?? ''} />
      <TextField
        label="Đến ngày"
        name="to"
        type="date"
        defaultValue={params.get('to') ?? ''}
        error={wrongOrder ? 'Phải từ “Từ ngày” trở đi.' : undefined}
      />
      <button type="submit">Lọc</button>
    </form>
  )
}

type SelectProps = { label: string; name: string; defaultValue: string; children: React.ReactNode }

function SelectField({ label, ...select }: SelectProps) {
  const id = useId()
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <select id={id} {...select} />
    </div>
  )
}

function Row({ transaction }: { transaction: Transaction }) {
  const { direction, amount, balanceAfter, note, status, createdAt } = transaction
  const incoming = direction === 'IN'
  return (
    <li className={status === 'SUCCESS' ? undefined : 'incomplete'}>
      <div>
        <strong>{title(transaction)}</strong>
        <p className="hint">
          <time dateTime={createdAt}>{formatDateTime(createdAt)}</time>
        </p>
        {note && <p className="hint">{note}</p>}
        {status === 'PENDING' && <p className="hint">Đang chờ</p>}
        {status === 'FAILED' && <p className="field-error">Thất bại</p>}
      </div>
      <div className="amount">
        <strong className={incoming ? 'incoming' : undefined}>
          {incoming ? '+' : '−'}
          {formatVnd(amount)}
        </strong>
        {balanceAfter !== null && <p className="hint">Số dư {formatVnd(balanceAfter)}</p>}
      </div>
    </li>
  )
}

function title({ type, direction, counterparty }: Transaction): string {
  if (type === 'TOPUP') return 'Nạp tiền'
  const name = counterparty?.maskedName ?? ''
  return direction === 'IN' ? `Nhận từ ${name}` : `Chuyển tới ${name}`
}
