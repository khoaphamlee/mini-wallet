# Changelog

All notable changes to this project are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.0.0] - 2026-12-24

The wallet is ready to be operated, not only to be used: stronger security, emails, a nightly check of all balances, monitoring with alerts, and a production setup with Docker Compose. There is still no public deployment, and no real money: the payment gateway is a mock.

### Upgrading from 0.1.0

- Run `docker compose up -d` first, because RabbitMQ and Mailpit are new. The database is migrated when the application starts. Accounts, balances and PINs keep working
- Do not go back to 0.1.0 afterwards: it refuses PINs that were used or set with 1.0.0

### Added

- Rate limits: login and registration 5 per minute per IP address, transfers 10 and recipient lookups 20 per minute per user. Over a limit the API returns 429 `RATE_LIMITED` with `Retry-After`
- Audit log in the new table `audit_logs`: logins, failed logins with the reason, and setting, changing and locking the PIN, with IP address and browser
- `GET /admin/wallets/{id}` and `PATCH /admin/wallets/{id}/status`: an admin can see, lock and unlock a customer's wallet. Every change is in the audit log with its reason
- Top-ups that nobody pays within 15 minutes become `FAILED` with the reason `PAYMENT_EXPIRED`. A payment that arrives after that is saved for a manual refund
- An email to everyone who receives a transfer or tops up. Events are saved with the money, published to RabbitMQ and handled once. To run the application, start the new containers with `docker compose up -d`
- Docker images for the backend and the frontend, published to GitHub Container Registry after every merge to `main`
- `deploy/compose.yaml` runs the whole application behind Caddy, with HTTPS as soon as there is a domain. Emails of the demo go to Mailpit at `/mail/`
- Metrics for Prometheus on their own port in production: transfers, top-ups, security events, waiting events and emails. Logs in production are JSON with the trace id and the user id
- Monitoring with Prometheus and Grafana at `/grafana/`, and alerts to Telegram, for example when the application is down, a request fails with 500 or balances do not match the ledger. An existing `deploy/.env` needs `GRAFANA_PASSWORD`. `deploy/setup-telegram.sh` connects a Telegram bot
- A reused refresh token is written to the audit log
- A [runbook](docs/runbook.md) for every alert, and load tests with k6 in `load-test/`
- Nightly reconciliation at 02:00 Vietnam time: compares balances, transactions and the ledger, and logs every difference as `ERROR`

### Changed

- Transfers are much faster, because checking a PIN needs less CPU: 200 per second on a laptop, with a p95 between 40 and 264 ms. Before, 100 per second were too many ([results](docs/performance.md))

### Security

- In production the application connects as a database user that can only add to the ledger and the audit log, never change them. Flyway uses another user. New settings: `DB_OWNER_USERNAME` and `DB_OWNER_PASSWORD`
- Entries of the audit log are deleted after 12 months, because they contain IP addresses
- Spring Boot 4.2.1, because 4.1.2 and its Tomcat 11.0.27 have known vulnerabilities. The affected features are not used here
- PIN hashes need a secret key that is not in the database, so a stolen database is not enough to guess PINs. Existing PINs keep working. New setting: `PIN_KEY` (at least 32 bytes). If it is lost, all users need a new PIN
- `Content-Security-Policy` and `Referrer-Policy` on every response of the API
- Passwords and PINs with a wrong format are no longer logged when DEBUG logs of Spring are on
- PostgreSQL and Redis from `docker-compose.yml` only accept connections from the same computer

### Fixed

- While PostgreSQL is down, requests fail after 5 seconds with 503 `SERVICE_BUSY` instead of waiting 30 seconds for a 500
- Registration returned 500 for a password longer than 72 bytes in UTF-8 and for a name with a NUL character. Both now return 400 `VALIDATION_ERROR` with the wrong field. Names with other control characters, such as line breaks, are refused too
- Registration no longer keeps a database connection busy while the password is hashed, so many registrations at once do not slow down other requests
- Two registrations at the same moment could report the wrong field as already in use, if the email contained the name of a database constraint
- A header with characters that are not allowed, for example in `Idempotency-Key`, returned 500. It now returns 400 `VALIDATION_ERROR`

### Known issues

- Reloading the web app logs the user out, because tokens are kept in memory only
- Email addresses and phone numbers are not verified, and a forgotten password or PIN cannot be reset
- There are no automatic backups of the database
- Admins have no screens. Refunds are done by hand
- The published Docker images only run on Intel and AMD processors (`amd64`)

## [0.1.0] - 2026-12-23

First release (MVP): a user can register, top up through a mock payment gateway, send money by phone number and review the history, in the browser or through the REST API. It runs locally only; there is no public deployment yet.

### Added

**Accounts**

- Registration with email and Vietnamese phone number; each account gets a wallet
- Login with JWT access tokens (15 minutes) and refresh tokens that work only once (7 days)
- Transaction PIN, locked for 15 minutes after 5 wrong attempts

**Money**

- Top-ups from 10,000 to 50,000,000 VND through a mock gateway with an HMAC-signed callback
- Transfers by phone number, from 1,000 to 20,000,000 VND each and at most 50,000,000 VND per day
- Recipient lookup that shows only a masked name
- Transaction history with filters and pagination
- Double-entry ledger for every successful transaction

**Correctness**

- Row locks taken in a fixed order, so parallel transfers neither overdraw a wallet nor deadlock. Tested with 100 parallel transfers through the API
- `Idempotency-Key` for top-ups and transfers, tracked in Redis and backed by a unique constraint in PostgreSQL. Transfers keep working while Redis is down

**Web app**

- Register, log in, set and change the PIN, top up, transfer and history, in Vietnamese, for phones and desktops, light and dark

### Known issues

- Registration returns 500 instead of 400 for a password longer than 72 bytes (possible with fewer than 72 characters if they have Vietnamese accents) and for a name with a NUL character. No account is created
- A top-up that is never paid stays `PENDING`: the job that expires it is planned for week 10
- There is no rate limiting yet, so registration and recipient lookup can be used to find out which phone numbers have an account
- Reloading the web app logs the user out, because tokens are kept in memory only

[Unreleased]: https://github.com/khoaphamlee/mini-wallet/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/khoaphamlee/mini-wallet/compare/v0.1.0...v1.0.0
[0.1.0]: https://github.com/khoaphamlee/mini-wallet/releases/tag/v0.1.0
