import type { ComponentProps } from 'react'
import { TextField } from './TextField'

/** Six digits, hidden, with the number keyboard on phones. */
export function PinField(props: ComponentProps<typeof TextField>) {
  return (
    <TextField
      type="password"
      inputMode="numeric"
      autoComplete="off"
      pattern="[0-9]{6}"
      maxLength={6}
      title="6 chữ số"
      required
      {...props}
    />
  )
}
