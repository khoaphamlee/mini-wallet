# Mini Wallet

[![CI](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml/badge.svg)](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml)

An e-wallet, with a Spring Boot API and a React web app, that keeps every balance correct under concurrent requests, client retries and network failures. Users top up their wallet, send money to each other by phone number and review a clear transaction history.

It is a portfolio project built the way a production team would build it: requirements and design documents first, architecture decision records, migrations, automated tests and CI on every pull request.

> **Status:** the MVP ([`v0.1.0`](CHANGELOG.md)) is complete and runs locally. Security hardening, events and reconciliation are done since then. Monitoring and load tests too ([results](docs/performance.md)). Next: deployment.

| Home | Transfer | History |
| --- | --- | --- |
| <img src="docs/images/home.jpg" width="250" alt="Home screen with the balance and links to transfer, top up and history"> | <img src="docs/images/transfer.jpg" width="250" alt="Confirmation of a transfer with the recipient's masked name, amount, note and PIN field"> | <img src="docs/images/history.jpg" width="250" alt="Transaction history with filters for type, status and dates"> |

## Features

**MVP**

- Register, log in and refresh tokens (JWT)
- Transaction PIN, locked for 15 minutes after 5 failed attempts
- Top up through a mock payment gateway with an HMAC-signed callback
- Transfer between wallets by phone number, with per-transaction and daily limits
- Transaction history with filters and pagination

**Since the MVP:** rate limits per user and per IP address, shared through Redis; an insert-only audit log for logins and PIN changes; admins can lock and unlock wallets through the API; an email to everyone who receives money, sent through RabbitMQ; unpaid top-ups expire; a nightly reconciliation compares every balance with the ledger.

## Engineering highlights

| Problem | Approach |
| --- | --- |
| Two transfers drain the same wallet at the same time | Pessimistic row locks (`SELECT ... FOR UPDATE`) taken in ascending wallet id order to avoid deadlocks, plus `CHECK (balance >= 0)` in the database |
| A client retries a request after a timeout | `Idempotency-Key` header tracked in Redis, backed by a unique constraint in PostgreSQL |
| Proving where every balance change came from | Double-entry ledger: each successful transaction writes entries that sum to zero |
| Rounding errors in money | Amounts stored as `BIGINT` in VND, never floating point |
| Losing events between the database commit and the message broker | Transactional outbox: events are saved with the money, then published with confirms ([ADR 0004](docs/adr/0004-outbox-pattern.md)) |

## Tech stack

Java 21 · Spring Boot 4.2 · Spring Security · Spring Data JPA · PostgreSQL 17 · Flyway · Redis 8 · RabbitMQ 4 · JUnit 5 · Testcontainers · Docker Compose · GitHub Actions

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

### Locking a wallet as an admin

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

## Conventions

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `chore:`).
- `main` is protected: every change goes through a pull request and must pass CI.
- Java code is formatted with Spotless (Palantir Java Format).
