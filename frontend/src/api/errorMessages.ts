import { ApiError } from './client'

/** Chosen by `code`, which never changes. `title` and `detail` are English texts that may. */
const MESSAGES: Record<string, string> = {
  VALIDATION_ERROR: 'Thông tin chưa hợp lệ. Vui lòng kiểm tra lại.',
  INVALID_CREDENTIALS: 'Email hoặc mật khẩu không đúng.',
  INVALID_TOKEN: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.',
  EMAIL_ALREADY_EXISTS: 'Email này đã được đăng ký.',
  PHONE_ALREADY_EXISTS: 'Số điện thoại này đã được đăng ký.',
  INVALID_PIN: 'Mã PIN không đúng. Sai 5 lần liên tiếp sẽ bị khóa 15 phút.',
  PIN_LOCKED: 'Mã PIN đang bị khóa vì nhập sai nhiều lần. Vui lòng thử lại sau 15 phút.',
  PIN_NOT_SET: 'Bạn chưa đặt mã PIN. Hãy đặt mã PIN ở trang chính trước khi chuyển tiền.',
  WALLET_LOCKED: 'Ví của bạn hoặc của người nhận đang bị khóa.',
  WALLET_NOT_FOUND: 'Tài khoản này chưa có ví.',
  RECIPIENT_NOT_FOUND: 'Không tìm thấy ví của số điện thoại này.',
  SELF_TRANSFER_NOT_ALLOWED: 'Bạn không thể chuyển tiền cho chính mình.',
  INSUFFICIENT_BALANCE: 'Số dư không đủ.',
  DAILY_LIMIT_EXCEEDED: 'Vượt hạn mức chuyển 50.000.000 ₫ mỗi ngày.',
  AMOUNT_OUT_OF_RANGE: 'Mỗi lần chuyển từ 1.000 ₫ đến 20.000.000 ₫.',
  RATE_LIMITED: 'Bạn thao tác quá nhanh. Vui lòng thử lại sau ít phút.',
  SERVICE_BUSY: 'Hệ thống đang bận. Vui lòng thử lại.',
  NETWORK_ERROR: 'Không kết nối được máy chủ. Vui lòng thử lại.',
}

export function errorMessage(error: unknown): string {
  const known = error instanceof ApiError ? MESSAGES[error.code] : undefined
  return known ?? 'Có lỗi xảy ra. Vui lòng thử lại.'
}
