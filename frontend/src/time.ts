const DATE_TIME = new Intl.DateTimeFormat('vi-VN', {
  // Always Vietnam time, also on a device in another time zone. The date filters use the same days.
  timeZone: 'Asia/Ho_Chi_Minh',
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
})

/** Formats a time from the API, e.g. `2026-12-22T18:05:00Z` as `01:05 23/12/2026`. */
export function formatDateTime(iso: string): string {
  return DATE_TIME.format(new Date(iso))
}
