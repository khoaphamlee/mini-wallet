# Mini Wallet

[![CI](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml/badge.svg)](https://github.com/khoaphamlee/mini-wallet/actions/workflows/ci.yml)

An e-wallet, with a Spring Boot API and a React web app, that keeps every balance correct under concurrent requests, client retries and network failures. Users top up their wallet, send money to each other by phone number and review a clear transaction history.

It is a portfolio project built the way a production team would build it: requirements and design documents first, architecture decision records, migrations, automated tests and CI on every pull request.

> **Status:** the MVP ([`v0.1.0`](CHANGELOG.md)) is complete and runs locally. Next: security hardening, events and reconciliation, then deployment.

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

**Since the MVP:** rate limits per user and per IP address, shared through Redis; an insert-only audit log for logins and PIN changes.

**Planned:** email notifications through RabbitMQ, nightly balance reconciliation, admin tools to lock and unlock wallets.

## Engineering highlights

| Problem | Approach |
| --- | --- |
| Two transfers drain the same wallet at the same time | Pessimistic row locks (`SELECT ... FOR UPDATE`) taken in ascending wallet id order to avoid deadlocks, plus `CHECK (balance >= 0)` in the database |
| A client retries a request after a timeout | `Idempotency-Key` header tracked in Redis, backed by a unique constraint in PostgreSQL |
| Proving where every balance change came from | Double-entry ledger: each successful transaction writes entries that sum to zero |
| Rounding errors in money | Amounts stored as `BIGINT` in VND, never floating point |
| Losing events between the database commit and the message broker | Transactional outbox (planned) |

## Tech stack

Java 21 · Spring Boot 4.1 · Spring Security · Spring Data JPA · PostgreSQL 17 · Flyway · Redis 7 · JUnit 5 · Testcontainers · Docker Compose · GitHub Actions

Frontend: React 19 · TypeScript · Vite · React Router · Vitest

## Getting started

Prerequisites: JDK 21, Docker and Node.js 26.

```bash
# 1. Start PostgreSQL and Redis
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

### Running the tests

```bash
cd backend
./mvnw verify

cd ../frontend
npm run lint
npm test
npm run build
```

Integration tests start their own PostgreSQL and Redis containers through Testcontainers, so Docker must be running. `verify` also checks code formatting; run `./mvnw spotless:apply` to fix it.

## Project structure

```
mini-wallet/
├── backend/              Spring Boot application
├── frontend/             React application
├── docs/                 Requirements, design documents and ADRs
├── CHANGELOG.md          What changed in each release
├── docker-compose.yml    PostgreSQL and Redis for local development
└── .github/              CI workflow and pull request template
```

## Documentation

The design documents are written in Vietnamese; newer documents are in English.

- [Product requirements](docs/PRD.md)
- [Architecture](docs/architecture.md)
- [Database design](docs/database.md) and [ERD](docs/erd.png)
- [API specification (OpenAPI)](docs/openapi.yaml)
- [Architecture decision records](docs/adr/)
- [Performance notes](docs/performance.md)
- [Changelog](CHANGELOG.md)

## Conventions

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `chore:`).
- `main` is protected: every change goes through a pull request and must pass CI.
- Java code is formatted with Spotless (Palantir Java Format).
