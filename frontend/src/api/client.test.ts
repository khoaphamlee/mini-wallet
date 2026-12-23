import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBackend, problem, type Call } from '../testing'
import { login, logout } from './auth'
import { request } from './client'
import { getTokens, setTokens } from './session'

const OLD = { accessToken: 'access-1', refreshToken: 'refresh-1' }
const NEW = { accessToken: 'access-2', refreshToken: 'refresh-2' }

/** Accepts only the second access token, like a backend after the first one expired. */
function expiredAccessToken(call: Call) {
  if (call.path === '/auth/refresh') return { status: 200, body: NEW }
  return call.token === NEW.accessToken ? { status: 200, body: { ok: true } } : problem(401, 'INVALID_TOKEN')
}

const refreshes = (calls: Call[]) => calls.filter((call) => call.path === '/auth/refresh')

beforeEach(() => setTokens(OLD))
afterEach(() => setTokens(null))

describe('expired access token', () => {
  it('is refreshed and the request is sent again', async () => {
    const calls = fakeBackend(expiredAccessToken)

    await expect(request('GET', '/users/me')).resolves.toEqual({ ok: true })

    expect(calls.map((call) => call.path)).toEqual(['/users/me', '/auth/refresh', '/users/me'])
    expect(refreshes(calls)[0]).toMatchObject({ token: null, body: { refreshToken: 'refresh-1' } })
    expect(getTokens()).toEqual(NEW)
  })

  // The backend would treat a second use of the same refresh token as theft and end every session.
  it('is refreshed only once for requests that fail together', async () => {
    const calls = fakeBackend(expiredAccessToken)

    await Promise.all([request('GET', '/users/me'), request('GET', '/wallets/me'), request('GET', '/transactions')])

    expect(refreshes(calls)).toHaveLength(1)
  })

  it('is not refreshed again by a request that fails after the refresh', async () => {
    let answerSlowRequest = () => {}
    const slow = new Promise<void>((resolve) => (answerSlowRequest = resolve))
    const calls = fakeBackend(async (call) => {
      if (call.path === '/slow' && call.token === OLD.accessToken) await slow
      return expiredAccessToken(call)
    })

    const slowRequest = request('GET', '/slow')
    await request('GET', '/users/me')
    answerSlowRequest()

    await expect(slowRequest).resolves.toEqual({ ok: true })
    expect(refreshes(calls)).toHaveLength(1)
  })

  it('ends the session if the refresh token is not valid either', async () => {
    fakeBackend(() => problem(401, 'INVALID_TOKEN'))

    await expect(request('GET', '/users/me')).rejects.toMatchObject({ code: 'INVALID_TOKEN' })

    expect(getTokens()).toBeNull()
  })

  it('keeps the session if the refresh fails for another reason', async () => {
    fakeBackend((call) =>
      call.path === '/auth/refresh' ? problem(503, 'SERVICE_BUSY') : problem(401, 'INVALID_TOKEN'),
    )

    await expect(request('GET', '/users/me')).rejects.toMatchObject({ code: 'SERVICE_BUSY' })

    expect(getTokens()).toEqual(OLD)
  })

  it('does not log the user in again after a logout during the refresh', async () => {
    fakeBackend((call) => {
      if (call.path === '/auth/refresh') setTokens(null)
      return expiredAccessToken(call)
    })

    await expect(request('GET', '/users/me')).rejects.toMatchObject({ code: 'INVALID_TOKEN' })

    expect(getTokens()).toBeNull()
  })
})

describe('login and logout', () => {
  it('does not refresh when the password is wrong', async () => {
    const calls = fakeBackend(() => problem(401, 'INVALID_CREDENTIALS'))

    await expect(login('a@example.com', 'wrong')).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' })

    expect(calls).toHaveLength(1)
  })

  it('keeps tokens out of browser storage', async () => {
    fakeBackend(() => ({ status: 200, body: NEW }))

    await login('a@example.com', 'Password1')

    expect(getTokens()).toEqual(NEW)
    expect(localStorage).toHaveLength(0)
    expect(sessionStorage).toHaveLength(0)
    expect(document.cookie).toBe('')
  })

  it('revokes the newest refresh token, even if the access token expired', async () => {
    const calls = fakeBackend((call) =>
      call.path === '/auth/logout' && call.token === NEW.accessToken ? { status: 204 } : expiredAccessToken(call),
    )

    await logout()

    expect(calls.at(-1)).toMatchObject({ path: '/auth/logout', body: { refreshToken: 'refresh-2' } })
    expect(getTokens()).toBeNull()
  })

  it('forgets the tokens even if the backend cannot be reached', async () => {
    vi.stubGlobal('fetch', () => Promise.reject(new TypeError('Failed to fetch')))

    await logout()

    expect(getTokens()).toBeNull()
  })
})

describe('errors without a code', () => {
  it('reports a missing answer as NETWORK_ERROR', async () => {
    vi.stubGlobal('fetch', () => Promise.reject(new TypeError('Failed to fetch')))
    await expect(request('GET', '/users/me')).rejects.toMatchObject({ code: 'NETWORK_ERROR' })
  })

  it('reports an error page from a proxy as NETWORK_ERROR', async () => {
    vi.stubGlobal('fetch', async () => new Response('<html>Bad gateway</html>', { status: 502 }))
    await expect(request('GET', '/users/me')).rejects.toMatchObject({ code: 'NETWORK_ERROR' })
  })
})
