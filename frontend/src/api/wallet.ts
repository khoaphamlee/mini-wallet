import { request } from './client'

export type Wallet = { id: string; balance: number; currency: string; status: 'ACTIVE' | 'LOCKED'; updatedAt: string }

export type Recipient = { phone: string; maskedName: string }

export type Transfer = {
  id: string
  referenceCode: string
  amount: number
  balanceAfter: number
  counterparty: Recipient
  note: string | null
}

/** Everything that identifies one transfer. The same key must always go with the same content. */
export type TransferAttempt = { idempotencyKey: string; recipient: Recipient; amount: number; note: string }

export function getWallet(): Promise<Wallet> {
  return request('GET', '/wallets/me')
}

export function lookUpRecipient(phone: string): Promise<Recipient> {
  return request('GET', `/recipients/lookup?phone=${encodeURIComponent(phone)}`)
}

export function transfer({ idempotencyKey, recipient, amount, note }: TransferAttempt, pin: string): Promise<Transfer> {
  return request('POST', '/transfers', { idempotencyKey, body: { toPhone: recipient.phone, amount, note, pin } })
}
