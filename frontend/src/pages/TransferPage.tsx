import { useState } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../api/client'
import { lookUpRecipient, transfer, type Recipient, type Transfer, type TransferAttempt } from '../api/wallet'
import { formatVnd, MAX_TRANSFER, MIN_TRANSFER, parseVnd } from '../money'
import { ErrorAlert } from './ErrorAlert'
import { PinField } from './PinField'
import { TextField } from './TextField'
import { useSubmit } from './useSubmit'

type Step = 'recipient' | 'details' | 'confirm'

/** Phone number, then the recipient's masked name with amount and note, then the PIN (US-07, US-08). */
export function TransferPage() {
  const [step, setStep] = useState<Step>('recipient')
  const [recipient, setRecipient] = useState<Recipient | null>(null)
  const [attempt, setAttempt] = useState<TransferAttempt | null>(null)
  const [result, setResult] = useState<Transfer | null>(null)

  /**
   * One idempotency key per transfer (US-09). Going back and confirming the same content again keeps the
   * key, because the first request may have reached the backend. Other content is another transfer.
   */
  function confirmDetails(to: Recipient, amount: number, note: string) {
    const unchanged = attempt?.recipient.phone === to.phone && attempt.amount === amount && attempt.note === note
    if (!unchanged) setAttempt({ idempotencyKey: crypto.randomUUID(), recipient: to, amount, note })
    setStep('confirm')
  }

  return (
    <main className="card">
      {result ? (
        <Success transfer={result} />
      ) : step === 'confirm' && attempt ? (
        <ConfirmStep attempt={attempt} onBack={() => setStep('details')} onDone={setResult} />
      ) : step === 'details' && recipient ? (
        <DetailsStep
          recipient={recipient}
          previous={attempt}
          onBack={() => setStep('recipient')}
          onNext={(amount, note) => confirmDetails(recipient, amount, note)}
        />
      ) : (
        <RecipientStep
          previous={recipient}
          onNext={(found) => {
            setRecipient(found)
            setStep('details')
          }}
        />
      )}
    </main>
  )
}

function RecipientStep({ previous, onNext }: { previous: Recipient | null; onNext: (recipient: Recipient) => void }) {
  const { onSubmit, error, pending } = useSubmit(async (form) => onNext(await lookUpRecipient(String(form.get('phone')))))
  const invalidPhone = error instanceof ApiError && error.code === 'VALIDATION_ERROR'

  return (
    <>
      <h1>Chuyển tiền</h1>
      {!invalidPhone && <ErrorAlert error={error} />}
      <form onSubmit={onSubmit}>
        <TextField
          label="Số điện thoại người nhận"
          name="phone"
          type="tel"
          autoComplete="off"
          defaultValue={previous?.phone}
          error={invalidPhone ? 'Nhập số di động Việt Nam, ví dụ 0901234567.' : undefined}
          autoFocus
          required
        />
        <button type="submit" disabled={pending}>
          {pending ? 'Đang tìm…' : 'Tiếp tục'}
        </button>
      </form>
      <p className="switch">
        <Link to="/">Về trang chính</Link>
      </p>
    </>
  )
}

type DetailsProps = {
  recipient: Recipient
  previous: TransferAttempt | null
  onBack: () => void
  onNext: (amount: number, note: string) => void
}

function DetailsStep({ recipient, previous, onBack, onNext }: DetailsProps) {
  const [invalidAmount, setInvalidAmount] = useState(false)
  const range = `Từ ${formatVnd(MIN_TRANSFER)} đến ${formatVnd(MAX_TRANSFER)}.`
  const { onSubmit } = useSubmit(async (form) => {
    const amount = parseVnd(String(form.get('amount')))
    const valid = amount !== null && amount >= MIN_TRANSFER && amount <= MAX_TRANSFER
    setInvalidAmount(!valid)
    if (valid) onNext(amount, String(form.get('note')).trim())
  })

  return (
    <>
      <h1>Chuyển tới {recipient.maskedName}</h1>
      <p className="hint">{recipient.phone}. Hãy kiểm tra đúng tên người nhận.</p>
      <form className="actions" onSubmit={onSubmit}>
        <TextField
          label="Số tiền (₫)"
          name="amount"
          inputMode="numeric"
          autoComplete="off"
          defaultValue={previous?.amount}
          hint={range}
          error={invalidAmount ? `Số tiền chưa hợp lệ. ${range}` : undefined}
          autoFocus
          required
        />
        <TextField
          label="Ghi chú (không bắt buộc)"
          name="note"
          autoComplete="off"
          maxLength={100}
          defaultValue={previous?.note}
        />
        <button type="submit">Tiếp tục</button>
        <button type="button" className="secondary" onClick={onBack}>
          Đổi người nhận
        </button>
      </form>
    </>
  )
}

/** After these errors the money may already have been sent, or may still be on its way. */
const UNKNOWN_RESULT = ['NETWORK_ERROR', 'DUPLICATE_REQUEST', 'INTERNAL_ERROR', 'UNKNOWN_ERROR']

type ConfirmProps = { attempt: TransferAttempt; onBack: () => void; onDone: (transfer: Transfer) => void }

function ConfirmStep({ attempt, onBack, onDone }: ConfirmProps) {
  const { onSubmit, error, pending } = useSubmit(async (form) => onDone(await transfer(attempt, String(form.get('pin')))))
  const unknownResult = error instanceof ApiError && UNKNOWN_RESULT.includes(error.code)

  return (
    <>
      <h1>Xác nhận chuyển tiền</h1>
      <dl>
        <dt>Người nhận</dt>
        <dd>
          {attempt.recipient.maskedName}
          <br />
          {attempt.recipient.phone}
        </dd>
        <dt>Số tiền</dt>
        <dd>
          <strong>{formatVnd(attempt.amount)}</strong>
        </dd>
        {attempt.note && (
          <>
            <dt>Ghi chú</dt>
            <dd>{attempt.note}</dd>
          </>
        )}
      </dl>
      {unknownResult ? (
        <p className="alert" role="alert">
          Chưa rõ giao dịch đã thành công hay chưa. Hãy bấm “Thử lại”: bạn sẽ không bị trừ tiền hai lần.
        </p>
      ) : (
        <ErrorAlert error={error} />
      )}
      <form onSubmit={onSubmit}>
        <PinField label="Mã PIN" name="pin" autoFocus />
        <button type="submit" disabled={pending}>
          {pending ? 'Đang chuyển…' : unknownResult ? 'Thử lại' : `Chuyển ${formatVnd(attempt.amount)}`}
        </button>
        {/* A new transfer now could send the money twice, so the only way on is to ask again. */}
        {!unknownResult && (
          <button type="button" className="secondary" disabled={pending} onClick={onBack}>
            Sửa thông tin
          </button>
        )}
      </form>
    </>
  )
}

function Success({ transfer }: { transfer: Transfer }) {
  return (
    <>
      <h1 role="status">Chuyển tiền thành công</h1>
      <p className="balance">{formatVnd(transfer.amount)}</p>
      <p className="hint">
        tới {transfer.counterparty.maskedName}, {transfer.counterparty.phone}
      </p>
      <dl className="actions">
        <dt>Mã giao dịch</dt>
        <dd>{transfer.referenceCode}</dd>
        <dt>Số dư còn lại</dt>
        <dd>{formatVnd(transfer.balanceAfter)}</dd>
      </dl>
      <Link className="button" to="/">
        Về trang chính
      </Link>
    </>
  )
}
