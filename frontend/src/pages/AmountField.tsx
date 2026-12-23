import { formatVnd, type AmountRange } from '../money'
import { TextField } from './TextField'

type Props = { range: AmountRange; invalid: boolean; defaultValue?: number }

export function AmountField({ range, invalid, defaultValue }: Props) {
  const hint = `Từ ${formatVnd(range.min)} đến ${formatVnd(range.max)}.`
  return (
    <TextField
      label="Số tiền (₫)"
      name="amount"
      inputMode="numeric"
      autoComplete="off"
      defaultValue={defaultValue}
      hint={hint}
      error={invalid ? `Số tiền chưa hợp lệ. ${hint}` : undefined}
      autoFocus
      required
    />
  )
}
