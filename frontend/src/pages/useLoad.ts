import { useCallback, useEffect, useState } from 'react'

type Result<T> = { load: () => Promise<T>; version: number; data: T | null; error: unknown }

/**
 * Loads data when the page opens, when `load` changes and after `reload()`. Until the new answer is
 * there, `data` and `error` keep the old one and `loading` is true.
 *
 * @param load a function that stays the same between renders: a module function or from `useCallback`
 */
export function useLoad<T>(load: () => Promise<T>) {
  const [version, setVersion] = useState(0)
  const [result, setResult] = useState<Result<T> | null>(null)

  useEffect(() => {
    // An older, slower answer must not replace a newer one.
    let outdated = false
    load().then(
      (data) => !outdated && setResult({ load, version, data, error: null }),
      (error) => !outdated && setResult({ load, version, data: null, error }),
    )
    return () => {
      outdated = true
    }
  }, [load, version])

  return {
    data: result?.data ?? null,
    error: result?.error ?? null,
    loading: result?.load !== load || result.version !== version,
    reload: useCallback(() => setVersion((current) => current + 1), []),
  }
}
