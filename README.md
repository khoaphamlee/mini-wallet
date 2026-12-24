# Mini Wallet

[![CI](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml/badge.svg)](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml)

An e-wallet, with a Spring Boot API and a React web app, that keeps every balance correct under concurrent requests, client retries and network failures. Users top up their wallet, send money to each other by phone number and review a clear transaction history.

It is a portfolio project built the way a production team would build it: requirements and design documents first, architecture decision records, migrations, automated tests and CI on every pull request.

<img src="docs/images/demo.gif" width="300" align="right" alt="Sending 150,000 dong: phone number, masked name and amount, PIN, result, history, and the balance of the recipient">

**In short**

- **Money is never lost or created.** Row locks, idempotency keys and a double-entry ledger, checked by a job every night
- **Tested under load:** 200 transfers per second, p95 between 40 and 264 ms on a laptop, and every balance matched the ledger afterwards ([results](docs/performance.md))
- **More than 400 backend tests** against real PostgreSQL, Redis and RabbitMQ, at least 70% coverage in every package with business rules
- **Ready to operate:** Docker Compose starts everything behind Caddy, with dashboards, alerts to Telegram and a [runbook](docs/runbook.md)

> **Status:** complete except for a public deployment. There is no real money: the payment gateway is a mock. Changes since `v0.1.0` are in the [changelog](CHANGELOG.md).

<details>
<summary>Screenshots</summary>

| Home | Transfer | History |
| --- | --- | --- |
| <img src="docs/images/home.jpg" width="250" alt="Home screen with the balance and links to transfer, top up and history"> | <img src="docs/images/transfer.jpg" width="250" alt="Confirmation of a transfer with the recipient's masked name, amount, note and PIN field"> | <img src="docs/images/history.jpg" width="250" alt="Transaction history with filters for type, status and dates"> |

</details>

<br clear="both">

## Features

- Register and log in with short-lived access tokens and rotating refresh tokens. A stolen refresh token that is used again ends all sessions
- Transfer by phone number, confirmed with a PIN. Limits per transfer and per day. 5 wrong PINs lock it for 15 minutes
- Top up through a mock payment gateway with an HMAC-signed callback. Unpaid top-ups expire
- Transaction history with filters and pages
- An email to everyone who receives money
- Admins can lock and unlock wallets through the API. Logins, PIN changes and locks are in an audit log that the application cannot change
- Rate limits per user and per IP address

## Architecture

A modular monolith ([ADR 0001](docs/adr/0001-modular-monolith.md)): one application with separate modules, so that money moves in one database transaction.

```mermaid
flowchart LR
    browser([Browser]) --> caddy[Caddy<br/>HTTPS, React app]
    gateway[Mock payment gateway] -->|signed callback| caddy
    caddy --> app[Spring Boot<br/>auth, wallet, transfer,<br/>payment, ledger, ...]
    app --> pg[(PostgreSQL<br/>wallets, ledger, outbox)]
    app --> redis[(Redis<br/>idempotency, rate limits)]
    app <-->|events| mq[[RabbitMQ]]
    app --> mail[Mail server]
    prometheus[Prometheus] --> app
    prometheus --> alerts[Alertmanager] --> telegram([Telegram])
    grafana[Grafana] --> prometheus
```

What happens when a user sends money:

1. Redis checks the `Idempotency-Key`. A repeated request gets the first answer again.
2. The PIN and the recipient are checked before any wallet is locked.
3. In one database transaction: lock both wallets, check balance and daily limit, write the transaction, two ledger entries, both balances and an event.
4. After the commit, the event goes to RabbitMQ, and the recipient gets an email.

## Engineering highlights

| Problem | Approach |
| --- | --- |
| Two transfers use the same balance at the same time | Row locks (`SELECT ... FOR UPDATE`), always in the order of the wallet id to avoid deadlocks, plus `CHECK (balance >= 0)` in the database ([ADR 0003](docs/adr/0003-pessimistic-locking-for-transfers.md)) |
| A client repeats a request after a timeout | `Idempotency-Key` in Redis, backed by a unique constraint in PostgreSQL. It also works while Redis is down ([ADR 0007](docs/adr/0007-redis-idempotency-with-database-fallback.md)) |
| Proving where every balance comes from | Double-entry ledger: the entries of each transaction sum to zero. A nightly job compares it with all balances |
| Rounding errors | Amounts are `BIGINT` in VND, never floating point ([ADR 0002](docs/adr/0002-money-as-bigint.md)) |
| Losing events between the database and the message broker | Transactional outbox: the event is saved together with the money and published with confirms. The consumer handles each one once ([ADR 0004](docs/adr/0004-outbox-pattern.md)) |
| A 6-digit PIN is easy to guess if the database is stolen | The hash also needs a secret key that is not in the database. This allowed a cheaper BCrypt, and made transfers fast enough ([ADR 0010](docs/adr/0010-secret-key-for-pin-hashes.md)) |
| A bug in the application could change old records | The application uses a database user that can only add to the ledger and the audit log ([ADR 0009](docs/adr/0009-restricted-database-user.md)) |

## Tech stack

Java 21 · Spring Boot 4.2 · Spring Security · Spring Data JPA · PostgreSQL 17 · Flyway · Redis 8 · RabbitMQ 4 · JUnit 5 · Testcontainers · Docker Compose · GitHub Actions

Operations: Caddy · Prometheus · Alertmanager · Grafana · k6

Frontend: React 19 · TypeScript · Vite · React Router · Vitest

## Getting started

Prerequisites: JDK 21, Docker and Node.js 26.

```bash
# 1. Start PostgreSQL, Redis, RabbitMQ and Mailpit (emails: http://localhost:8025)
docker compose up -d

# 2. Run the backend with the default `local` profile
cd backend
./mvnw spring-boot:run      # Windows: mvnw spring-boot:run

# 3. In another terminal, run the frontend on http://localhost:5173
cd frontend
npm install
npm run dev
```

Flyway applies the database migrations when the application starts.

### Try it out

1. Open http://localhost:5173 and register two users. Any Vietnamese mobile number works, for example `0901234567` and `0907654321`; nothing is sent to it.
2. Log in as the first user, choose "Nạp tiền" (top up) and enter `500.000`. On the page of the mock gateway choose "Pay successfully", then go back to the first tab.
3. Set a PIN ("Đặt mã PIN"), then choose "Chuyển tiền" (transfer) and send money to the second user's phone number.
4. "Lịch sử giao dịch" (history) shows both transactions.

<details>
<summary>Locking a wallet as an admin</summary>

There is no screen for admins yet, and no way to become one through the API. Register a user for the admin, for example `admin@example.com`, and change the role in the local database:

```bash
docker compose exec postgres psql -U wallet -d wallet -c "UPDATE users SET role = 'ADMIN' WHERE email = 'admin@example.com'"
```

Log in after that, because the role is part of the token. Copy the `accessToken` from the answer; it is valid for 15 minutes.

```bash
curl -s http://localhost:8080/api/v1/auth/login -H 'Content-Type: application/json' -d '{"email": "admin@example.com", "password": "<password>"}'
```

Find the id of a wallet, then lock it. `ACTIVE` unlocks it again.

```bash
docker compose exec postgres psql -U wallet -d wallet -c "SELECT w.id, u.email, w.status FROM wallets w JOIN users u ON u.id = w.user_id"
```

```bash
curl -s -X PATCH http://localhost:8080/api/v1/admin/wallets/<wallet id>/status -H 'Authorization: Bearer <access token>' -H 'Content-Type: application/json' -d '{"status": "LOCKED", "reason": "Reported as stolen"}'
```

</details>

### Running the tests

```bash
cd backend
./mvnw verify

cd ../frontend
npm run lint
npm test
npm run build
```

Integration tests start their own PostgreSQL, Redis, RabbitMQ and Mailpit containers through Testcontainers, so Docker must be running. `verify` also checks code formatting; run `./mvnw spotless:apply` to fix it.

### Docker images

To run the whole application as in production, see [`deploy/README.md`](deploy/README.md). Every merge to `main` publishes `ghcr.io/khoaphamlee/mini-wallet/backend` and `.../frontend`, with the commit as tag. To build them yourself:

```bash
docker build -t mini-wallet-backend backend
docker build -t mini-wallet-frontend frontend
```

## Project structure

```
mini-wallet/
├── backend/              Spring Boot application
├── frontend/             React application
├── deploy/               The whole application on one server, with Caddy
├── load-test/            k6 load tests
├── docs/                 Requirements, design documents and ADRs
├── CHANGELOG.md          What changed in each release
├── docker-compose.yml    PostgreSQL, Redis, RabbitMQ and Mailpit for local development
└── .github/              CI workflows and pull request template
```

## Documentation

The design documents are written in Vietnamese; newer documents are in English.

- [Product requirements](docs/PRD.md)
- [Architecture](docs/architecture.md)
- [Database design](docs/database.md) and [ERD](docs/erd.png)
- [API specification (OpenAPI)](docs/openapi.yaml)
- [Architecture decision records](docs/adr/)
- [Runbook: what to do when something is wrong](docs/runbook.md)
- [Performance notes](docs/performance.md)
- [Security review (OWASP Top 10)](docs/security.md)
- [Changelog](CHANGELOG.md)

## What is missing

- A public deployment with backups. The images and the configuration are ready
- Email addresses and phone numbers are not verified
- There is no screen for admins, and refunds are done by hand
- "Forgot password" and "forgot PIN"

## Conventions

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `chore:`).
- `main` is protected: every change goes through a pull request and must pass CI.
- Java code is formatted with Spotless (Palantir Java Format).
