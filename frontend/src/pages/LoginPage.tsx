import { Link, useLocation } from 'react-router'
import { login } from '../api/auth'
import { errorMessage } from '../api/errorMessages'
import { TextField } from './TextField'
import { useSubmit } from './useSubmit'

export function LoginPage() {
  // Set by RegisterPage after a successful registration.
  const registeredEmail: string | undefined = useLocation().state?.registeredEmail
  const { onSubmit, error, pending } = useSubmit((form) =>
    login(String(form.get('email')), String(form.get('password'))),
  )

  return (
    <main className="card">
      <h1>Đăng nhập</h1>
      {registeredEmail && !error && (
        <p className="notice" role="status">
          Đăng ký thành công. Mời bạn đăng nhập.
        </p>
      )}
      {error !== null && (
        <p className="alert" role="alert">
          {errorMessage(error)}
        </p>
      )}
      <form onSubmit={onSubmit}>
        <TextField
          label="Email"
          name="email"
          type="email"
          autoComplete="username"
          defaultValue={registeredEmail}
          required
        />
        <TextField label="Mật khẩu" name="password" type="password" autoComplete="current-password" required />
        <button type="submit" disabled={pending}>
          {pending ? 'Đang đăng nhập…' : 'Đăng nhập'}
        </button>
      </form>
      <p className="switch">
        Chưa có tài khoản? <Link to="/register">Đăng ký</Link>
      </p>
    </main>
  )
}
