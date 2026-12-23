import { getTokens, setTokens, type Tokens } from './session'

const TIMEOUT_MS = 15_000

export type FieldViolation = { field: string; message: string }

/** Every failed call throws this. `code` is a backend `ErrorCode`, or `NETWORK_ERROR` without an answer. */
export class ApiError extends Error {
  readonly code: string
  readonly fieldErrors: FieldViolation[]

  constructor(code: string, fieldErrors: FieldViolation[] = []) {
    super(code)
    this.name = 'ApiError'
    this.code = code
    this.fieldErrors = fieldErrors
  }
}

type RequestOptions = {
  /** A function is called again for the retry after a refresh, so it can use the new tokens. */
  body?: object | (() => object)
  /** False for endpoints that work without a token, where 401 does not mean "token expired". */
  auth?: boolean
  idempotencyKey?: string
}

/** Calls the API. If the access token has expired, gets a new one and tries once more. */
export async function request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
  const used = options.auth === false ? null : getTokens()

  let response = await send(method, path, options, used)
  // A 401 comes before the backend does any work, so sending the same request again is safe.
  if (response.status === 401 && used) {
    response = await send(method, path, options, await refresh(used))
  }

  if (!response.ok) {
    throw await toApiError(response)
  }
  return (response.status === 204 ? undefined : await response.json()) as T
}

async function send(method: string, path: string, options: RequestOptions, tokens: Tokens | null) {
  const { body, idempotencyKey } = options
  const headers: Record<string, string> = {}
  if (body) headers['Content-Type'] = 'application/json'
  if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey
  if (tokens) headers['Authorization'] = `Bearer ${tokens.accessToken}`
  try {
    return await fetch(`/api/v1${path}`, {
      method,
      headers,
      body: body && JSON.stringify(typeof body === 'function' ? body() : body),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    })
  } catch {
    throw new ApiError('NETWORK_ERROR')
  }
}

let refreshing: Promise<Tokens> | null = null

/**
 * Returns tokens newer than the ones that got a 401.
 *
 * A refresh token works only once, and the backend ends all sessions of the user when an old one comes
 * back. So requests that fail together must share one refresh, and a request that fails later must use
 * the tokens that are already there.
 */
function refresh(used: Tokens): Promise<Tokens> {
  const current = getTokens()
  if (!current) return Promise.reject(new ApiError('INVALID_TOKEN'))
  if (current !== used) return Promise.resolve(current)

  refreshing ??= callRefresh(used).finally(() => {
    refreshing = null
  })
  return refreshing
}

async function callRefresh(used: Tokens): Promise<Tokens> {
  const response = await send('POST', '/auth/refresh', { body: { refreshToken: used.refreshToken } }, null)
  if (!response.ok) {
    // Only 401 means that the session is over. After a 503 the same refresh token still works.
    if (response.status === 401 && getTokens() === used) setTokens(null)
    throw await toApiError(response)
  }
  const fresh = (await response.json()) as Tokens
  // The user may have logged out while this request was running; do not log them in again.
  if (getTokens() !== used) throw new ApiError('INVALID_TOKEN')
  setTokens(fresh)
  return fresh
}

async function toApiError(response: Response): Promise<ApiError> {
  try {
    const problem = await response.json()
    if (typeof problem.code === 'string') return new ApiError(problem.code, problem.errors)
  } catch {
    // Not JSON: the answer came from a proxy and not from the backend.
  }
  return new ApiError(response.status >= 500 ? 'NETWORK_ERROR' : 'UNKNOWN_ERROR')
}
