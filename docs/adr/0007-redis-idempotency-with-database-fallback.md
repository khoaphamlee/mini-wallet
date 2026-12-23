# ADR 0007: Track idempotency keys in Redis, and keep working without it

- Status: Accepted
- Date: 23/12/2026

## Context

`POST /transfers` and `POST /topups` must never move money twice for one `Idempotency-Key` (PRD US-09, BR-10, NFR-2). A repeated request gets the first response, and a request that arrives while the first one is still running gets 409 `DUPLICATE_REQUEST`.

PostgreSQL already stops duplicates with `UNIQUE (created_by, idempotency_key)`, but it cannot see a request that has not committed yet. Redis can, and it answers repeated requests without using a database connection. The question is what happens when Redis is slow, down, or has lost its data.

## Decision

- `IdempotencyService` claims the key `idem:{userId}:{key}` with one `SET NX GET PX 60000`. It either saves `PROCESSING` or returns the value already there, so there is no gap between checking and claiming.
- After success, the value becomes `DONE` with the response body, for 24 hours. After any error the key is deleted, so the client can retry.
- Each claim has a random `owner`. Lua scripts change or delete the key only while it still holds this claim. A request that ran for more than 60 seconds therefore cannot overwrite the claim of its retry.
- **Fail open:** if Redis cannot be reached, the request runs anyway, with a WARN in the log. The unique constraint is the guarantee; Redis is an optimisation and gives the 409.
- Redis commands time out after 1 second instead of the default 60.
- Both layers use the same request hash (`requestHash` in `TransferService` and `TopupService`), without the PIN.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| **Redis first, PostgreSQL as the guarantee, fail open** (chosen) | Transfers work while Redis is down. Still no double debit | Two layers to understand and test |
| Redis first, reject requests when Redis is down | Simpler to reason about | A Redis outage stops all payments, although the database could protect them |
| PostgreSQL only | One system, always consistent | A duplicate waits for the wallet lock instead of getting 409 at once. Every repeat uses a database connection |
| Redis only | Simplest code | Lost data or a crash between commit and `DONE` could debit twice |

## Consequences

- Without Redis there is no 409: a parallel duplicate waits for the first request and then gets the same result.
- If Redis fails after a claim was saved, or the application dies while processing, repeats of that request get 409 for up to 60 seconds. This is safe, and the client can try again later.
- A repeated top-up returns the original response, with status `PENDING`, even if it has been paid since then.
- Every new endpoint that uses `IdempotencyService` needs its own protection in the database.
- `/actuator/health` returns 503 while Redis is down, although transfers still work. So the deployment asks `/actuator/health/readiness` instead, which only looks at PostgreSQL (#71).
