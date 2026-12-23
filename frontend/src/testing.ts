import { vi } from 'vitest'

export type Call = { path: string; token: string | null; idempotencyKey: string | null; body: unknown }
export type Answer = { status: number; body?: unknown }

/** Replaces `fetch` with a small fake backend and records every call. Throw in `answer` for a lost connection. */
export function fakeBackend(answer: (call: Call) => Answer | Promise<Answer>): Call[] {
  const calls: Call[] = []
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const headers = new Headers(init.headers)
    const call: Call = {
      path: url.replace('/api/v1', ''),
      token: headers.get('Authorization')?.replace('Bearer ', '') ?? null,
      idempotencyKey: headers.get('Idempotency-Key'),
      body: init.body ? JSON.parse(String(init.body)) : undefined,
    }
    calls.push(call)
    const { status, body } = await answer(call)
    return new Response(body === undefined ? null : JSON.stringify(body), { status })
  })
  return calls
}

export const problem = (status: number, code: string, errors?: unknown) => ({ status, body: { code, errors } })
