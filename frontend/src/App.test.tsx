import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, expect, it } from 'vitest'
import { getTokens, setTokens } from './api/session'
import { App } from './App'
import { fakeBackend, problem } from './testing'

const TOKENS = { accessToken: 'access-1', refreshToken: 'refresh-1' }
const USER = { id: '1', email: 'an@example.com', phone: '+84901234567', fullName: 'Nguyen Van An' }

afterEach(() => {
  cleanup()
  setTokens(null)
})

function open(path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
  return userEvent.setup()
}

const heading = (name: string) => screen.findByRole('heading', { name })

it('sends a visitor without a session to the login page', async () => {
  fakeBackend(() => ({ status: 500 }))
  open('/')
  await heading('Đăng nhập')
})

it('logs in, shows the user and logs out', async () => {
  const calls = fakeBackend((call) => {
    if (call.path === '/auth/login') return { status: 200, body: TOKENS }
    return call.path === '/users/me' ? { status: 200, body: USER } : { status: 204 }
  })
  const user = open('/login')

  await user.type(screen.getByLabelText('Email'), 'an@example.com')
  await user.type(screen.getByLabelText('Mật khẩu'), 'Password1')
  await user.click(screen.getByRole('button', { name: 'Đăng nhập' }))
  await heading('Xin chào, Nguyen Van An')
  expect(calls[0].body).toEqual({ email: 'an@example.com', password: 'Password1' })

  await user.click(screen.getByRole('button', { name: 'Đăng xuất' }))
  await heading('Đăng nhập')
  expect(getTokens()).toBeNull()
})

it('shows a login error by its code and keeps what the user typed', async () => {
  fakeBackend(() => problem(401, 'INVALID_CREDENTIALS'))
  const user = open('/login')

  await user.type(screen.getByLabelText('Email'), 'an@example.com')
  await user.type(screen.getByLabelText('Mật khẩu'), 'wrong{Enter}')

  expect((await screen.findByRole('alert')).textContent).toBe('Email hoặc mật khẩu không đúng.')
  expect(screen.getByLabelText<HTMLInputElement>('Email').value).toBe('an@example.com')
})

it('sends the form only once on a double click', async () => {
  const calls = fakeBackend(async () => {
    await new Promise((resolve) => setTimeout(resolve, 50))
    return problem(401, 'INVALID_CREDENTIALS')
  })
  const user = open('/login')
  await user.type(screen.getByLabelText('Email'), 'an@example.com')
  await user.type(screen.getByLabelText('Mật khẩu'), 'wrong')

  await user.dblClick(screen.getByRole('button', { name: 'Đăng nhập' }))

  await screen.findByRole('alert')
  expect(calls).toHaveLength(1)
})

async function fillRegistration(user: ReturnType<typeof userEvent.setup>, phone: string) {
  await user.type(screen.getByLabelText('Họ tên'), 'Nguyen Van An')
  await user.type(screen.getByLabelText('Số điện thoại'), phone)
  await user.type(screen.getByLabelText('Email'), 'an@example.com')
  await user.type(screen.getByLabelText('Mật khẩu'), 'Password1')
  await user.click(screen.getByRole('button', { name: 'Đăng ký' }))
}

it('registers and continues on the login page', async () => {
  const calls = fakeBackend(() => ({ status: 201, body: USER }))
  const user = open('/register')

  await fillRegistration(user, '0901234567')

  await heading('Đăng nhập')
  expect(screen.getByRole('status').textContent).toContain('Đăng ký thành công')
  expect(screen.getByLabelText<HTMLInputElement>('Email').value).toBe('an@example.com')
  expect(calls[0].body).toEqual({
    fullName: 'Nguyen Van An',
    phone: '0901234567',
    email: 'an@example.com',
    password: 'Password1',
  })
})

it('marks the field that the backend refused', async () => {
  fakeBackend(() => problem(400, 'VALIDATION_ERROR', [{ field: 'phone', message: 'must be a mobile number' }]))
  const user = open('/register')

  await fillRegistration(user, '123')

  await screen.findByText('Nhập số di động Việt Nam, ví dụ 0901234567.')
  expect(screen.getByLabelText('Số điện thoại').getAttribute('aria-invalid')).toBe('true')
  expect(screen.getByLabelText('Email').getAttribute('aria-invalid')).toBe('false')
})

it('shows a registration conflict by its code', async () => {
  fakeBackend(() => problem(409, 'PHONE_ALREADY_EXISTS'))
  const user = open('/register')

  await fillRegistration(user, '0901234567')

  expect((await screen.findByRole('alert')).textContent).toBe('Số điện thoại này đã được đăng ký.')
})
