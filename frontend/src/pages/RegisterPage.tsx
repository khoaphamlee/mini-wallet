import { Link, useNavigate } from 'react-router'
import { register } from '../api/auth'
import { ApiError } from '../api/client'
import { ErrorAlert } from './ErrorAlert'
import { TextField } from './TextField'
import { useSubmit } from './useSubmit'

const PASSWORD_RULE = 'Từ 8 đến 72 ký tự, có ít nhất một chữ cái và một chữ số.'

/** The backend decides what is valid and names the wrong fields; its messages are in English. */
const FIELD_MESSAGES: Record<string, string> = {
  email: 'Email không hợp lệ.',
  phone: 'Nhập số di động Việt Nam, ví dụ 0901234567.',
  fullName: 'Họ tên có từ 1 đến 100 ký tự.',
  // The limit is 72 bytes in UTF-8, so the counter of the input does not notice every long password.
  password: `${PASSWORD_RULE} Chữ có dấu tính là 2 đến 3 ký tự.`,
}

export function RegisterPage() {
  const navigate = useNavigate()
  const { onSubmit, error, pending } = useSubmit(async (form) => {
    const email = String(form.get('email'))
    await register({
      email,
      phone: String(form.get('phone')),
      fullName: String(form.get('fullName')),
      password: String(form.get('password')),
    })
    await navigate('/login', { state: { registeredEmail: email } })
  })

  function fieldError(field: string) {
    const invalid = error instanceof ApiError && error.fieldErrors.some((violation) => violation.field === field)
    return invalid ? FIELD_MESSAGES[field] : undefined
  }

  return (
    <main className="card">
      <h1>Đăng ký</h1>
      <ErrorAlert error={error} />
      <form onSubmit={onSubmit}>
        <TextField label="Họ tên" name="fullName" autoComplete="name" maxLength={100} required error={fieldError('fullName')} />
        <TextField label="Số điện thoại" name="phone" type="tel" autoComplete="tel" required error={fieldError('phone')} />
        <TextField label="Email" name="email" type="email" autoComplete="username" maxLength={254} required error={fieldError('email')} />
        <TextField
          label="Mật khẩu"
          name="password"
          type="password"
          autoComplete="new-password"
          minLength={8}
          maxLength={72}
          required
          hint={PASSWORD_RULE}
          error={fieldError('password')}
        />
        <button type="submit" disabled={pending}>
          {pending ? 'Đang đăng ký…' : 'Đăng ký'}
        </button>
      </form>
      <p className="switch">
        Đã có tài khoản? <Link to="/login">Đăng nhập</Link>
      </p>
    </main>
  )
}
