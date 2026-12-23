const VND = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' })

/** BR-04. Checked here so the user learns it before entering the PIN; the backend checks it again. */
export const MIN_TRANSFER = 1_000
export const MAX_TRANSFER = 20_000_000

export function formatVnd(amount: number): string {
  return VND.format(amount)
}

/** Reads `30000`, `30.000` or `30 000`. Anything else, such as `30,5` or `1.5`, is null and never guessed. */
export function parseVnd(text: string): number | null {
  const trimmed = text.trim()
  return /^(\d+|\d{1,3}([. ]\d{3})+)$/.test(trimmed) ? Number(trimmed.replace(/[. ]/g, '')) : null
}
