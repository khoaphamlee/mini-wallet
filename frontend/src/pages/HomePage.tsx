import { useState } from 'react'
import { Link } from 'react-router'
import { getCurrentUser, logout } from '../api/auth'
import { getWallet } from '../api/wallet'
import { formatVnd } from '../money'
import { ErrorAlert } from './ErrorAlert'
import { useLoad } from './useLoad'

export function HomePage() {
  const { data: user, error: userError } = useLoad(getCurrentUser)
  const { data: wallet, error: walletError } = useLoad(getWallet)
  const [loggingOut, setLoggingOut] = useState(false)

  return (
    <main className="card">
      <h1>{user ? `Xin chào, ${user.fullName}` : 'Mini Wallet'}</h1>
      <ErrorAlert error={userError ?? walletError} />

      {wallet && (
        <section aria-label="Ví của bạn">
          <p className="hint">Số dư</p>
          <p className="balance">{formatVnd(wallet.balance)}</p>
          <p className="hint">Trạng thái: {wallet.status === 'ACTIVE' ? 'Đang hoạt động' : 'Đang bị khóa'}</p>
        </section>
      )}

      <div className="actions">
        {user?.pinSet && wallet?.status === 'ACTIVE' && (
          <Link className="button" to="/transfer">
            Chuyển tiền
          </Link>
        )}
        {wallet?.status === 'ACTIVE' && (
          <Link className="button secondary" to="/topup">
            Nạp tiền
          </Link>
        )}
        {wallet && (
          <Link className="button secondary" to="/history">
            Lịch sử giao dịch
          </Link>
        )}
        {user && (
          <Link className={user.pinSet ? 'button secondary' : 'button'} to="/pin">
            {user.pinSet ? 'Đổi mã PIN' : 'Đặt mã PIN để chuyển tiền'}
          </Link>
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
      </div>
    </main>
  )
}
