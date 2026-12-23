import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { getCurrentUser, setPin } from '../api/auth'
import { ErrorAlert } from './ErrorAlert'
import { PinField } from './PinField'
import { useLoad } from './useLoad'
import { useSubmit } from './useSubmit'

/** Sets the first PIN, or changes it, which needs the current one (US-04). */
export function PinPage() {
  const navigate = useNavigate()
  const { data: user, error: loadError } = useLoad(getCurrentUser)
  const [mismatch, setMismatch] = useState(false)
  const { onSubmit, error, pending } = useSubmit(async (form) => {
    const newPin = String(form.get('newPin'))
    const different = newPin !== form.get('repeatedPin')
    setMismatch(different)
    if (different) return
    await setPin(user?.pinSet ? String(form.get('currentPin')) : null, newPin)
    await navigate('/')
  })

  return (
    <main className="card">
      <h1>{user?.pinSet ? 'Đổi mã PIN' : 'Đặt mã PIN'}</h1>
      <ErrorAlert error={loadError ?? error} />
      {user && (
        <form onSubmit={onSubmit}>
          {user.pinSet && <PinField label="Mã PIN hiện tại" name="currentPin" />}
          <PinField label="Mã PIN mới" name="newPin" hint="6 chữ số, dùng để xác nhận mỗi lần chuyển tiền." />
          <PinField
            label="Nhập lại mã PIN mới"
            name="repeatedPin"
            error={mismatch ? 'Hai mã PIN không giống nhau.' : undefined}
          />
          <button type="submit" disabled={pending}>
            {pending ? 'Đang lưu…' : 'Lưu mã PIN'}
          </button>
        </form>
      )}
      <p className="switch">
        <Link to="/">Về trang chính</Link>
      </p>
    </main>
  )
}
