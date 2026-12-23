import { useEffect, useState } from 'react'
import { getCurrentUser, logout, type User } from '../api/auth'
import { errorMessage } from '../api/errorMessages'

/** Only shows who is logged in. The balance and transfers come with #18. */
export function HomePage() {
  const [user, setUser] = useState<User | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [loggingOut, setLoggingOut] = useState(false)

  useEffect(() => {
    let left = false
    getCurrentUser().then(
      (loaded) => !left && setUser(loaded),
      (caught) => !left && setError(caught),
    )
    return () => {
      left = true
    }
  }, [])

  return (
    <main className="card">
      <h1>{user ? `Xin chào, ${user.fullName}` : 'Mini Wallet'}</h1>
      {error !== null && (
        <p className="alert" role="alert">
          {errorMessage(error)}
        </p>
      )}
      {user && (
        <p className="hint">
          {user.email} · {user.phone}
        </p>
      )}
      <button
        type="button"
        className="secondary"
        disabled={loggingOut}
        onClick={() => {
          setLoggingOut(true)
          void logout()
        }}
      >
        Đăng xuất
      </button>
    </main>
  )
}
