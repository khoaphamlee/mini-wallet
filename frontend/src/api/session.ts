import { useSyncExternalStore } from 'react'

export type Tokens = { accessToken: string; refreshToken: string }

/**
 * Tokens live only in this variable. Scripts injected into the page can read localStorage, and there a
 * stolen refresh token would stay useful for days. The price: reloading the page logs the user out.
 */
let tokens: Tokens | null = null
const listeners = new Set<() => void>()

export function getTokens(): Tokens | null {
  return tokens
}

export function setTokens(next: Tokens | null) {
  tokens = next
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

/** Components that use this render again when the user logs in or out, or when the session ends. */
export function useLoggedIn(): boolean {
  return useSyncExternalStore(subscribe, () => tokens !== null)
}
