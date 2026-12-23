const VND = new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' })

/**
 * Limits for one transaction, both included (BR-03, BR-04). Checked here so the user learns them early;
 * the backend checks them again.
 */
export type AmountRange = { min: number; max: number }

export const TOPUP_RANGE: AmountRange = { min: 10_000, max: 50_000_000 }
export const TRANSFER_RANGE: AmountRange = { min: 1_000, max: 20_000_000 }

export function formatVnd(amount: number): string {
  return VND.format(amount)
}

/** Reads `30000`, `30.000` or `30 000`. Anything else, such as `30,5` or `1.5`, is null and never guessed. */
export function parseVnd(text: string): number | null {
  const trimmed = text.trim()
  return /^(\d+|\d{1,3}([. ]\d{3})+)$/.test(trimmed) ? Number(trimmed.replace(/[. ]/g, '')) : null
}

/** Like `parseVnd`, but also null for an amount outside the range. */
export function parseAmount(text: string, { min, max }: AmountRange): number | null {
  const amount = parseVnd(text)
  return amount !== null && amount >= min && amount <= max ? amount : null
}
