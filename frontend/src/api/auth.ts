import { request } from './client'
import { getTokens, setTokens, type Tokens } from './session'

export type User = {
  id: string
  email: string
  phone: string
  fullName: string
  role: 'CUSTOMER' | 'ADMIN'
  pinSet: boolean
  createdAt: string
}

export type Registration = { email: string; phone: string; fullName: string; password: string }

export function register(registration: Registration): Promise<User> {
  return request('POST', '/auth/register', { body: registration, auth: false })
}

export async function login(email: string, password: string): Promise<void> {
  setTokens(await request<Tokens>('POST', '/auth/login', { body: { email, password }, auth: false }))
}

/** Always ends the session in this browser, even if the backend cannot be reached. */
export async function logout(): Promise<void> {
  try {
    // Read when sending: a refresh during this call replaces the token that has to be revoked.
    await request('POST', '/auth/logout', { body: () => ({ refreshToken: getTokens()?.refreshToken }) })
  } catch {
    // The refresh token then stays valid on the server until it expires, but this browser forgets it.
  } finally {
    setTokens(null)
  }
}

/** @param currentPin null when the user has no PIN yet */
export function setPin(currentPin: string | null, newPin: string): Promise<void> {
  return request('PUT', '/users/me/pin', { body: { currentPin, newPin } })
}

export function getCurrentUser(): Promise<User> {
  return request('GET', '/users/me')
}
