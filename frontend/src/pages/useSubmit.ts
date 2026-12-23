import { useState, type FormEvent } from 'react'

/** Runs the action when the form is submitted, and keeps its error and whether it is still running. */
export function useSubmit(action: (form: FormData) => Promise<void>) {
  const [error, setError] = useState<unknown>(null)
  const [pending, setPending] = useState(false)

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    // Read once here instead of keeping every input, and the password, in React state.
    const form = new FormData(event.currentTarget)
    setPending(true)
    setError(null)
    try {
      await action(form)
    } catch (caught) {
      setError(caught)
    } finally {
      setPending(false)
    }
  }

  return { onSubmit, error, pending }
}
