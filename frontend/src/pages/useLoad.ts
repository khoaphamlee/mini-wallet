import { useEffect, useState } from 'react'

/** Loads data when the page opens. Pass a function that stays the same, not one created while rendering. */
export function useLoad<T>(load: () => Promise<T>) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<unknown>(null)

  useEffect(() => {
    let left = false
    load().then(
      (loaded) => !left && setData(loaded),
      (caught) => !left && setError(caught),
    )
    return () => {
      left = true
    }
  }, [load])

  return { data, error }
}
