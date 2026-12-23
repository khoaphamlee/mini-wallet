import { ApiError } from './client'

/** Chosen by `code`, which never changes. `title` and `detail` are English texts that may. */
const MESSAGES: Record<string, string> = {
  VALIDATION_ERROR: 'Thông tin chưa hợp lệ. Vui lòng kiểm tra lại.',
  INVALID_CREDENTIALS: 'Email hoặc mật khẩu không đúng.',
  INVALID_TOKEN: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.',
  EMAIL_ALREADY_EXISTS: 'Email này đã được đăng ký.',
  PHONE_ALREADY_EXISTS: 'Số điện thoại này đã được đăng ký.',
  RATE_LIMITED: 'Bạn thao tác quá nhanh. Vui lòng thử lại sau ít phút.',
  SERVICE_BUSY: 'Hệ thống đang bận. Vui lòng thử lại.',
  NETWORK_ERROR: 'Không kết nối được máy chủ. Vui lòng thử lại.',
}

export function errorMessage(error: unknown): string {
  const known = error instanceof ApiError ? MESSAGES[error.code] : undefined
  return known ?? 'Có lỗi xảy ra. Vui lòng thử lại.'
}
