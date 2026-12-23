import { vi } from 'vitest'

export type Call = { path: string; token: string | null; body: unknown }
type Answer = { status: number; body?: unknown }

/** Replaces `fetch` with a small fake backend and records every call. */
export function fakeBackend(answer: (call: Call) => Answer | Promise<Answer>): Call[] {
  const calls: Call[] = []
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const call: Call = {
      path: url.replace('/api/v1', ''),
      token: new Headers(init.headers).get('Authorization')?.replace('Bearer ', '') ?? null,
      body: init.body ? JSON.parse(String(init.body)) : undefined,
    }
    calls.push(call)
    const { status, body } = await answer(call)
    return new Response(body === undefined ? null : JSON.stringify(body), { status })
  })
  return calls
}

export const problem = (status: number, code: string, errors?: unknown) => ({ status, body: { code, errors } })
