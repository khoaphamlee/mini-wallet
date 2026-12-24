# Mini Wallet — Specification

One-page specification for contributors and coding agents. It condenses the design documents in `docs/` (written in Vietnamese). If this file and `docs/` disagree, `docs/` wins, unless `PROGRESS.md` records a newer decision.

| Detail | Where |
| --- | --- |
| Requirements, user stories, business rules | [`docs/PRD.md`](docs/PRD.md) |
| Modules, flows, idempotency, security, errors, jobs, deployment | [`docs/architecture.md`](docs/architecture.md) |
| Tables, constraints, indexes, DBML | [`docs/database.md`](docs/database.md), [`docs/erd.png`](docs/erd.png) |
| REST API contract | [`docs/openapi.yaml`](docs/openapi.yaml) |
| Security review (OWASP Top 10) | [`docs/security.md`](docs/security.md) |
| Architecture decisions | [`docs/adr/`](docs/adr/) (0001–0010) |

## 1. Product

An internal e-wallet for small groups (friends, clubs, travel groups). Each user has one wallet, tops it up through a payment gateway, sends money to others by phone number and reviews a clear history.

The technical goal matters as much as the product goal: **balances are always correct**, even with network failures, duplicate requests and concurrent requests.

Roles: `CUSTOMER` (end user), `ADMIN` (operations: lock and unlock wallets), and the system (background jobs).

## 2. Scope

**MVP, milestone `v0.1.0` (week 8)**

| Code | Feature |
| --- | --- |
| F1 | Register, log in, log out, refresh token |
| F2 | Set and change a transaction PIN |
| F3 | Wallet created on registration, view balance |
| F4 | Top up through a mock payment gateway |
| F5 | Look up a recipient by phone number |
| F6 | Transfer between two wallets, with PIN and limits |
| F7 | Transaction history: filter by type, status, date range; pagination |

**After MVP (weeks 9–12)**

| Code | Feature |
| --- | --- |
| F8 | Rate limiting, audit log |
| F9 | Email notification when money is received (RabbitMQ, outbox pattern) |
| F10 | Nightly balance reconciliation job |
| F11 | Job that fails top-ups still `PENDING` after 15 minutes |
| F12 | Admin: view, lock and unlock wallets |

**Out of scope:** real bank accounts and withdrawals, multiple currencies (VND only), eKYC, mobile apps, microservices (ADR 0001), automatic refunds.

## 3. Business rules

| Code | Rule |
| --- | --- |
| BR-01 | Money is VND stored as an integer `BIGINT` in dong. Never `double` or `float` (ADR 0002) |
| BR-02 | A customer wallet balance is never negative |
| BR-03 | Top-up per request: 10,000 to 50,000,000 VND |
| BR-04 | Transfer per request: 1,000 to 20,000,000 VND |
| BR-05 | Daily transfer limit: 50,000,000 VND, per Vietnam calendar day (UTC+7), counting `SUCCESS` transfers only |
| BR-06 | PIN: 6 digits. 5 wrong attempts in a row lock transfers for 15 minutes. A correct PIN resets the counter |
| BR-07 | A successful transaction is never updated or deleted |
| BR-08 | A locked wallet cannot send or receive, but can still see its balance and history |
| BR-09 | A top-up still `PENDING` after 15 minutes becomes `FAILED` |
| BR-10 | `Idempotency-Key` is required on endpoints that create transactions: a UUID, valid 24 hours, scoped per user |
| BR-11 | Transfer note: at most 100 characters |
| BR-12 | Password: at least 8 characters with at least one letter and one digit; at most 72 bytes in UTF-8 (BCrypt) |
| BR-13 | Access token 15 minutes, refresh token 7 days, refresh tokens are single use |
| BR-14 | Rate limits: login 5 and registration 5 per minute per IP; transfers 10 and recipient lookups 20 per minute per user |

## 4. Non-functional requirements

| Code | Requirement | Verified by |
| --- | --- | --- |
| NFR-1 | 100 concurrent transfers from one wallet end with the correct balance, never negative | Concurrency test in CI |
| NFR-2 | The same `Idempotency-Key` never debits twice | Integration test |
| NFR-3 | Transfer API p95 under 300 ms at 200 requests/s | k6 load test |
| NFR-4 | History API p95 under 200 ms for a wallet with 100,000 transactions | k6 load test |
| NFR-5 | Passwords and PINs hashed with BCrypt; passwords, PINs and tokens never logged | Code review, log tests |
| NFR-6 | Users only see and act on their own wallet and transactions | Cross-access tests (`CrossAccessTests`) |
| NFR-7 | Every balance change traces back to a transaction and its ledger entries | Schema, reconciliation job |
| NFR-8 | Health check, metrics, JSON logs with `traceId` | Production check |
| NFR-9 | At least 70% test coverage on service and domain code | JaCoCo in CI |

## 5. API

Base path `/api/v1`. JSON in and out. Amounts are integers in VND. Timestamps are ISO 8601 UTC. Every endpoint needs `Authorization: Bearer <access token>` unless marked public. Full contract: `docs/openapi.yaml`.

| Method and path | Auth | Success | Main errors |
| --- | --- | --- | --- |
| `POST /auth/register` | Public | 201 `UserResponse` | 400 `VALIDATION_ERROR`, 409 `EMAIL_ALREADY_EXISTS` / `PHONE_ALREADY_EXISTS` |
| `POST /auth/login` | Public | 200 `TokenResponse` | 401 `INVALID_CREDENTIALS`, 429 `RATE_LIMITED` |
| `POST /auth/refresh` | Public | 200 `TokenResponse` | 401 `INVALID_TOKEN` |
| `POST /auth/logout` | Bearer | 204 | 401 |
| `GET /users/me` | Bearer | 200 `UserResponse` | 401 |
| `PUT /users/me/pin` | Bearer | 204 | 400 (also when `currentPin` is needed but missing), 401, 403 `INVALID_PIN` / `PIN_LOCKED` |
| `GET /wallets/me` | Bearer | 200 `WalletResponse` | 401, 404 `WALLET_NOT_FOUND` |
| `POST /topups` | Bearer + `Idempotency-Key` | 201 `TopupResponse` with `paymentUrl` | 400, 403 `WALLET_LOCKED`, 404 `WALLET_NOT_FOUND`, 409 `DUPLICATE_REQUEST`, 422 `AMOUNT_OUT_OF_RANGE` / `IDEMPOTENCY_KEY_REUSED` |
| `POST /payments/mock-gateway/callback` | Public, HMAC signature | 200 `CallbackAck` | 400 `INVALID_SIGNATURE` / `AMOUNT_MISMATCH`, 404 `PAYMENT_ORDER_NOT_FOUND` |
| `GET /recipients/lookup?phone=` | Bearer | 200 phone and masked name | 400, 401, 404 `RECIPIENT_NOT_FOUND` (also for a disabled user or a locked wallet) |
| `POST /transfers` | Bearer + `Idempotency-Key` | 201 `TransactionResponse` | 400, 403 PIN or `WALLET_LOCKED`, 404 `RECIPIENT_NOT_FOUND` / `WALLET_NOT_FOUND`, 409, 422 `INSUFFICIENT_BALANCE` / `DAILY_LIMIT_EXCEEDED` / `AMOUNT_OUT_OF_RANGE` / `SELF_TRANSFER_NOT_ALLOWED` / `IDEMPOTENCY_KEY_REUSED`, 429, 503 `SERVICE_BUSY` |
| `GET /transactions` | Bearer | 200 `TransactionPage` (newest first, 20 per page, max 100) | 400, 404 `WALLET_NOT_FOUND` |
| `GET /transactions/{id}` | Bearer | 200 `TransactionResponse` | 404 `TRANSACTION_NOT_FOUND` (also for other users' ids) |
| `GET /admin/wallets/{id}` | `ADMIN` | 200 `AdminWalletResponse` | 403, 404 |
| `PATCH /admin/wallets/{id}/status` | `ADMIN` | 200, writes an audit log | 400, 403, 404 |

## 6. Data model

PostgreSQL. The schema changes only through Flyway migrations; Hibernate runs with `ddl-auto: validate`. Conventions: `snake_case`, UUID primary keys (identity `BIGINT` for append-only `ledger_entries` and `audit_logs`), `TIMESTAMPTZ` in UTC, money as `BIGINT`, enums as `VARCHAR` with `CHECK`.

| Table | Purpose | Key constraints |
| --- | --- | --- |
| `users` | Accounts, password and PIN hashes, role, status | Unique email and phone |
| `wallets` | One per user plus the `SYSTEM_TOPUP` system wallet | `CHECK (type = 'SYSTEM' OR balance >= 0)` |
| `transactions` | Top-ups and transfers | `UNIQUE (created_by, idempotency_key)`, `amount > 0`, different wallets |
| `ledger_entries` | Double-entry ledger, insert only | Entries of a successful transaction sum to zero |
| `refresh_tokens` | SHA-256 hashes of refresh tokens | Unique hash |
| `payment_orders` | Top-up orders sent to the gateway | One per top-up transaction |
| `outbox_events` | Events waiting to be published to RabbitMQ | Partial index on `NEW` |
| `processed_events` | Events that a consumer has already handled | Primary key `(consumer, event_id)` |
| `audit_logs` | Security-relevant actions | Insert only |

## 7. Architecture

A **modular monolith** (ADR 0001): one Spring Boot application, one PostgreSQL, Redis for idempotency and rate limiting, RabbitMQ for events.

Modules: `auth`, `wallet`, `transaction`, `transfer`, `payment`, `ledger`, `audit`, `admin`, `notification`, `common`. Inside each module:

```
<module>/api           controllers, request and response DTOs
<module>/application   services and transactions
<module>/domain        entities, business rules, domain exceptions
<module>/infra         repositories and other technical adapters
```

Rules: a module calls another only through its public services, never its repositories or entities; no dependency cycles (`wallet`, `transaction` and `ledger` know nothing about `transfer` or `payment`).

### Transfer

1. Cheap checks without locks: PIN, amount, recipient, not self.
2. One database transaction: `SELECT ... FOR UPDATE` both wallets **in ascending id order** (ADR 0003, no deadlocks), then check wallet status and balance, insert the transaction (`SUCCESS`), check the daily total including it, write two ledger entries, update both balances, insert an outbox event.
3. Lock timeout 3 seconds (PostgreSQL `lock_timeout` on every connection), then 503 `SERVICE_BUSY`. Any exception rolls everything back.

### Top-up

1. `POST /topups` creates a `PENDING` transaction and a `CREATED` payment order (expires in 15 minutes) and returns the payment URL.
2. The gateway calls back with `signature = hex(HMAC-SHA256(secret, orderId|providerRef|amount|status))`. Lock the payment order row, check its status, then mark it `PAID`, the transaction `SUCCESS`, credit the user, write ledger entries (`SYSTEM_TOPUP` −amount, user +amount) and an outbox event. Duplicate callbacks are acknowledged with 200 and ignored. A late callback (order → `EXPIRED`), or a payment for a wallet that is now locked (order → `PAID`), also gets 200, but the transaction becomes `FAILED` and nothing is credited.
3. The `SYSTEM_TOPUP` wallet is never locked; its balance is recomputed by the reconciliation job (ADR 0005).
4. The mock gateway is a controller in the app, enabled only in the `local` and `demo` profiles.

### Idempotency (`POST /topups`, `POST /transfers`)

| Step | Action |
| --- | --- |
| 1 | Missing or invalid `Idempotency-Key` → 400 `IDEMPOTENCY_KEY_REQUIRED` |
| 2 | `requestHash = SHA-256(normalised body)`, excluding `pin` |
| 3 | Redis `SET idem:{userId}:{key} {PROCESSING, hash, owner} NX GET PX 60000` |
| 4 | On success, process; then store `{DONE, hash, body}` for 24 hours, only for 2xx. On any error delete the key. Both only while the key still holds this request's claim |
| 5 | If the key exists: different hash → 422 `IDEMPOTENCY_KEY_REUSED`; `PROCESSING` → 409 `DUPLICATE_REQUEST`; `DONE` → replay the stored response |
| 6 | Fallback, also when Redis is down (ADR 0007): `UNIQUE (created_by, idempotency_key)`; on violation return the existing transaction |

### Background jobs

| Job | Schedule | Work |
| --- | --- | --- |
| Outbox relay | Every 2 s | Up to 100 `NEW` events with `FOR UPDATE SKIP LOCKED`, publish with confirms, mark `SENT`; refused 10 times → `FAILED`. Events wait while RabbitMQ is down |
| Expire top-ups | Every minute | Orders past `expires_at` → `EXPIRED`, transaction → `FAILED` |
| Reconciliation | 02:00 Vietnam time | Each wallet balance equals the sum of its ledger; each transaction and the whole ledger sum to zero; recompute the system wallet. Differences are logged as `ERROR`, never corrected |

## 8. Errors

RFC 9457 Problem Details (`application/problem+json`) with two extra fields, `code` and `traceId`. The `X-Trace-Id` response header carries the same id. Validation errors add an `errors` list of `{field, message}`.

| Code | HTTP |
| --- | --- |
| `VALIDATION_ERROR`, `IDEMPOTENCY_KEY_REQUIRED`, `INVALID_SIGNATURE`, `AMOUNT_MISMATCH` | 400 |
| `INVALID_CREDENTIALS`, `INVALID_TOKEN` | 401 |
| `INVALID_PIN`, `PIN_LOCKED`, `PIN_NOT_SET`, `WALLET_LOCKED`, `ACCESS_DENIED` | 403 |
| `RECIPIENT_NOT_FOUND`, `TRANSACTION_NOT_FOUND`, `WALLET_NOT_FOUND`, `PAYMENT_ORDER_NOT_FOUND` | 404 |
| `EMAIL_ALREADY_EXISTS`, `PHONE_ALREADY_EXISTS`, `DUPLICATE_REQUEST` | 409 |
| `INSUFFICIENT_BALANCE`, `DAILY_LIMIT_EXCEEDED`, `AMOUNT_OUT_OF_RANGE`, `SELF_TRANSFER_NOT_ALLOWED`, `IDEMPOTENCY_KEY_REUSED` | 422 |
| `RATE_LIMITED` | 429 |
| `INTERNAL_ERROR` | 500 |
| `SERVICE_BUSY` | 503 |

Errors raised by Spring itself keep their status; 400 uses `VALIDATION_ERROR`, other statuses use the HTTP status name (for example `METHOD_NOT_ALLOWED`). Error codes are a contract with clients: never rename one.

## 9. Security

- Access token: JWT, HS256, 15 minutes, secret from configuration (ADR 0006). Refresh token: 256 random bits, only its hash stored, single use with rotation.
- Roles `CUSTOMER`, `ADMIN`; `/api/v1/admin/**` is `ADMIN` only. Data is always filtered by the user id from the token, never from the request.
- BCrypt for passwords (cost 10) and PINs (cost 8). PIN hashes also need a secret key that is not in the database (ADR 0010).
- Rate limiting with Bucket4j on Redis (BR-14, ADR 0008). Over a limit: 429 with `Retry-After`. While Redis is down, requests are allowed.
- The frontend keeps both tokens in memory only, never in browser storage, and refreshes them once when the API answers 401.
- CORS only for the frontend origin. Never log passwords, PINs, tokens or the `Authorization` header.
- Audit log (`audit_logs`, insert-only by a database trigger) for logins (success and failure), setting, changing and locking the PIN, and an admin locking or unlocking a wallet.

## 10. Tech stack and environments

Java 21, Spring Boot 4.2, Spring Security (OAuth2 Resource Server), Spring Data JPA, PostgreSQL 17, Flyway, Redis 8, RabbitMQ 4, JUnit 5, Testcontainers, Docker Compose, GitHub Actions. Frontend: React 19 + TypeScript (Vite), React Router, Vitest. Planned: Prometheus, Grafana, Caddy, k6.

| Environment | Profile | Notes |
| --- | --- | --- |
| Local | `local` (default) | `docker-compose.yml` runs PostgreSQL (port 5433) and Redis; backend runs from the IDE or `mvnw spring-boot:run` |
| Tests and CI | `local` (default) | Testcontainers starts its own PostgreSQL and Redis and overrides the connection settings |
| Production | `prod` | Secrets from environment variables: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_OWNER_USERNAME`, `DB_OWNER_PASSWORD` (ADR 0009), `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `RABBITMQ_*`, `MAIL_*`, `JWT_SECRET`, `PIN_KEY` (ADR 0010), `CORS_ALLOWED_ORIGINS`. `deploy/compose.yaml` sets all of them. Must run behind a reverse proxy with a private address that sets `X-Forwarded-For` (ADR 0008) |
| Demo | `prod,demo` | Adds the mock payment gateway: `MOCK_GATEWAY_BASE_URL`, `MOCK_GATEWAY_SECRET` (at least 32 bytes) |

## 11. Definition of done (per issue)

- Acceptance criteria of the GitHub issue met, with tests (integration tests use Testcontainers, not H2).
- `mvnw spotless:apply` and `mvnw verify` pass locally; for frontend changes also `npm run lint`, `npm test` and `npm run build`. CI `build` is green.
- Docs updated when behaviour, schema, API or a decision changes (`docs/`, `openapi.yaml`, a new ADR).
- One branch and one pull request per issue, `Closes #n` in the description, squash merge.
