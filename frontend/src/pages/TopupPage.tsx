import { useCallback, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { createTopup, getTransaction, type Topup, type Transaction } from '../api/transactions'
import { formatVnd, parseAmount, TOPUP_RANGE } from '../money'
import { formatDateTime } from '../time'
import { AmountField } from './AmountField'
import { ErrorAlert } from './ErrorAlert'
import { useLoad } from './useLoad'
import { useSubmit } from './useSubmit'

/** Creates a top-up order, then waits until the user has paid on the page of the payment gateway (US-06). */
export function TopupPage() {
  const [topup, setTopup] = useState<Topup | null>(null)
  return (
    <main className="card">
      {topup ? (
        <PaymentStep topup={topup} onRestart={() => setTopup(null)} />
      ) : (
        <AmountStep onCreated={setTopup} />
      )}
    </main>
  )
}

function AmountStep({ onCreated }: { onCreated: (topup: Topup) => void }) {
  const [invalidAmount, setInvalidAmount] = useState(false)
  // One key per amount, so trying again after a lost connection returns the same order. After a failed
  // payment this step starts anew, and with it the key: the old one would return the failed order.
  const attempt = useRef<{ idempotencyKey: string; amount: number } | null>(null)

  const { onSubmit, error, pending } = useSubmit(async (form) => {
    const amount = parseAmount(String(form.get('amount')), TOPUP_RANGE)
    setInvalidAmount(amount === null)
    if (amount === null) return
    if (attempt.current?.amount !== amount) attempt.current = { idempotencyKey: crypto.randomUUID(), amount }
    onCreated(await createTopup(attempt.current.idempotencyKey, amount))
  })

  return (
    <>
      <h1>Nạp tiền</h1>
      <ErrorAlert error={error} />
      <form onSubmit={onSubmit}>
        <AmountField range={TOPUP_RANGE} invalid={invalidAmount} />
        <button type="submit" disabled={pending}>
          {pending ? 'Đang tạo lệnh…' : 'Tiếp tục'}
        </button>
      </form>
      <HomeLink />
    </>
  )
}

function PaymentStep({ topup, onRestart }: { topup: Topup; onRestart: () => void }) {
  const { transactionId } = topup
  const {
    data: transaction,
    error,
    loading,
    reload,
  } = useLoad(useCallback(() => getTransaction(transactionId), [transactionId]))

  const waiting = transaction === null || transaction.status === 'PENDING'

  // The user comes back from the tab of the payment gateway. A final result never changes again (BR-07).
  useEffect(() => {
    if (!waiting) return
    const onReturn = () => {
      if (document.visibilityState === 'visible') reload()
    }
    // Phones may only send the first event, and two windows side by side only the second.
    document.addEventListener('visibilitychange', onReturn)
    window.addEventListener('focus', onReturn)
    return () => {
      document.removeEventListener('visibilitychange', onReturn)
      window.removeEventListener('focus', onReturn)
    }
  }, [reload, waiting])

  if (transaction?.status === 'SUCCESS') return <Success transaction={transaction} />
  if (transaction?.status === 'FAILED') return <Failure transaction={transaction} onRestart={onRestart} />

  return (
    <>
      <h1>Thanh toán {formatVnd(topup.amount)}</h1>
      <p className="hint">Trang thanh toán mở ở tab mới. Thanh toán xong, hãy quay lại đây để xem kết quả.</p>
      <dl className="actions">
        <dt>Mã giao dịch</dt>
        <dd>{topup.referenceCode}</dd>
        <dt>Thanh toán trước</dt>
        <dd>{formatDateTime(topup.expiresAt)}</dd>
      </dl>
      <ErrorAlert error={error} />
      <div className="actions">
        {/* A new tab, because the tokens are only in memory: leaving this page would log the user out. */}
        <a className="button" href={topup.paymentUrl} target="_blank" rel="noreferrer">
          Mở trang thanh toán
        </a>
        <button type="button" className="secondary" disabled={loading} onClick={reload}>
          {loading ? 'Đang kiểm tra…' : 'Kiểm tra kết quả'}
        </button>
      </div>
      <HomeLink />
    </>
  )
}

function Success({ transaction }: { transaction: Transaction }) {
  return (
    <>
      <h1 role="status">Nạp tiền thành công</h1>
      <p className="balance">{formatVnd(transaction.amount)}</p>
      <dl className="actions">
        <dt>Mã giao dịch</dt>
        <dd>{transaction.referenceCode}</dd>
        {transaction.balanceAfter !== null && (
          <>
            <dt>Số dư sau khi nạp</dt>
            <dd>{formatVnd(transaction.balanceAfter)}</dd>
          </>
        )}
      </dl>
      <Link className="button" to="/">
        Về trang chính
      </Link>
    </>
  )
}

const FAILURES: Record<string, string> = {
  PAYMENT_FAILED: 'Cổng thanh toán báo giao dịch không thành công.',
  PAYMENT_EXPIRED: 'Lệnh nạp đã quá hạn thanh toán.',
  WALLET_LOCKED: 'Ví của bạn đã bị khóa trước khi tiền về. Vui lòng liên hệ hỗ trợ để được hoàn tiền.',
}

function Failure({ transaction, onRestart }: { transaction: Transaction; onRestart: () => void }) {
  return (
    <>
      <h1>Nạp tiền không thành công</h1>
      <p className="alert" role="alert">
        {FAILURES[transaction.failureReason ?? ''] ?? 'Giao dịch không thành công.'} Số dư không thay đổi.
      </p>
      <p className="hint">Mã giao dịch: {transaction.referenceCode}</p>
      <div className="actions">
        <button type="button" onClick={onRestart}>
          Tạo lệnh nạp mới
        </button>
      </div>
      <HomeLink />
    </>
  )
}

function HomeLink() {
  return (
    <p className="switch">
      <Link to="/">Về trang chính</Link>
    </p>
  )
}
