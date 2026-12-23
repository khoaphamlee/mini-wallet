import { errorMessage } from '../api/errorMessages'

export function ErrorAlert({ error }: { error: unknown }) {
  if (error === null) return null
  return (
    <p className="alert" role="alert">
      {errorMessage(error)}
    </p>
  )
}
