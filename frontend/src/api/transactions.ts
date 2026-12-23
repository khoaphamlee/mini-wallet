import { request } from './client'
import type { Recipient } from './wallet'

export type Transaction = {
  id: string
  referenceCode: string
  type: 'TOPUP' | 'TRANSFER'
  status: 'PENDING' | 'SUCCESS' | 'FAILED'
  /** Relative to the current user. Top-ups are always `IN`. */
  direction: 'IN' | 'OUT'
  amount: number
  /** Null unless `SUCCESS`. */
  balanceAfter: number | null
  /** The other user of a transfer. Null for top-ups. */
  counterparty: Recipient | null
  note: string | null
  failureReason: string | null
  createdAt: string
}

/** `page` starts at 0. */
export type TransactionPage = { content: Transaction[]; page: number; totalElements: number; totalPages: number }

export type Topup = {
  transactionId: string
  referenceCode: string
  amount: number
  paymentUrl: string
  expiresAt: string
}

/** @param query the filters and the page as a query string, e.g. `type=TOPUP&page=1` */
export function getTransactions(query: string): Promise<TransactionPage> {
  return request('GET', `/transactions?${query}`)
}

export function getTransaction(id: string): Promise<Transaction> {
  return request('GET', `/transactions/${id}`)
}

/** Creates the order only. The balance changes after the user has paid on `paymentUrl`. */
export function createTopup(idempotencyKey: string, amount: number): Promise<Topup> {
  return request('POST', '/topups', { idempotencyKey, body: { amount } })
}
