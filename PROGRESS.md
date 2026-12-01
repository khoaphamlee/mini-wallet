# Progress

Last updated: 2026-12-01, with #9. Read together with [`SPEC.md`](SPEC.md) and [`CLAUDE.md`](CLAUDE.md).

**Status:** weeks 1–4 of the 12-week plan are done, about one week ahead of schedule. Week 5 is in progress: #7, #8 and #9 are done. MVP milestone `v0.1.0` is due 2027-01-03 (GitHub milestone "v0.1.0 MVP").

## Milestones

GitHub issue numbers in brackets. Project board: GitHub Projects "Mini Wallet" (auto-adds new issues and PRs).

### Done

- [x] Week 1 — Requirements: PRD, user stories, MVP scope (`docs/PRD.md`)
- [x] Week 2 — Design: ERD, architecture, OpenAPI, ADR 0001–0005
- [x] Week 3 — Project setup (PR #1)
  - [x] Repo, Spring Boot skeleton, docker-compose, Flyway `V1__init.sql`
  - [x] GitHub Actions CI (`build` job), ruleset on `main` (PR required, `build` must pass, no force push)
  - [x] Spotless (Palantir), PR template, English README, Projects board, 20 issues for weeks 4–8
- [x] Week 4 — Auth
  - [x] [#2] Unified error handling with ProblemDetail, `traceId` (PR #22)
  - [x] [#3] Stateless JWT security config, ADR 0006 (PR #23)
  - [x] [#4] Registration `POST /auth/register` (PR #24)
  - [x] [#5] Login `POST /auth/login`, access and refresh tokens (PR #25)
  - [x] [#6] Refresh rotation `POST /auth/refresh`, logout `POST /auth/logout` (PR #26)

### In progress

- [ ] Week 5 — Wallet and ledger
  - [x] [#7] Create wallet on registration, `GET /wallets/me` (US-01, US-05) (PR #28)
  - [x] [#8] Ledger service: double-entry entries (NFR-7) (PR #29)
  - [x] [#9] Top-up: create payment order with mock gateway, migration `V2` adds `payment_orders` (US-06)
  - [ ] [#10] Top-up: HMAC-signed callback credits the wallet (US-06)

### Not started

- [ ] Week 6 — Transfer
  - [ ] [#11] Set and change transaction PIN (US-04), including `GET /users/me`
  - [ ] [#12] Recipient lookup by phone (US-07)
  - [ ] [#13] Transfer with ordered pessimistic locks (US-08)
  - [ ] [#14] Transfer limits and business error codes (BR-04, BR-05, BR-11)
- [ ] Week 7 — Idempotency and frontend
  - [ ] [#15] Idempotency-Key with Redis (US-09)
  - [ ] [#16] Concurrency test: 100 parallel transfers (NFR-1)
  - [ ] [#17] Frontend: project setup and login page
  - [ ] [#18] Frontend: home and transfer screens
- [ ] Week 8 — History and MVP release
  - [ ] [#19] Transaction history API with filters and pagination (US-10)
  - [ ] [#20] Frontend: transaction history screen
  - [ ] [#21] Release `v0.1.0`
- [ ] Week 9 — Security: rate limiting, audit log; cross-access tests, OWASP Top 10 review
- [ ] Week 10 — Events and reconciliation: outbox, RabbitMQ, email on money received; nightly reconciliation; expire pending top-ups
- [ ] Week 11 — Deployment and monitoring: Dockerfile, CD pipeline, VPS, HTTPS, domain; Prometheus, Grafana, alerts, backup
- [ ] Week 12 — Measure and polish: k6 load test, `docs/performance.md`, README, demo GIF, runbook, tag `v1.0.0`

## Decisions made during implementation

These are settled and already in the code, but not written in `docs/` (or only partly).

**Stack and layout**

- Java 21, Spring Boot 4.1.2, Maven wrapper, PostgreSQL 17 (`postgres:17-alpine`), Redis 7 (`redis:7-alpine`). Testcontainers uses the same pinned images.
- Root package `com.khoaphamlee.wallet`; Maven project in `backend/`. Security lives in `common.security`, JWT in `auth.infra`, the shared `Clock` bean in `common.time`, `TraceIdFilter` in `common.web`.
- Migrations are split by when tables are needed: `V1` has only `users`, `wallets`, `transactions`, `ledger_entries`, `refresh_tokens` and seeds the `SYSTEM_TOPUP` wallet. `V2` adds `payment_orders` (#9); `outbox_events` and `audit_logs` later. Never edit a migration that has run.
- Local PostgreSQL is published on port **5433**, not 5432, because a PostgreSQL installed on the Windows machine already uses 5432.
- The JVM runs in **UTC**: `TimeZone.setDefault` in `WalletApplication.main` and `-Duser.timezone=UTC` in the Surefire `argLine`. Reason: Windows reports `Asia/Saigon`, which PostgreSQL 17 rejects. When JaCoCo is added, the `argLine` must become `@{argLine} -Duser.timezone=UTC`.
- Profiles: `local` is the default (also used by tests and CI); `prod` reads secrets from environment variables (see SPEC.md §10). The local JWT secret in `application-local.yaml` is for development and tests only.

**Code conventions**

- No `Service` interface plus `ServiceImpl`. Add an interface only when there are two or more implementations (for example `PaymentGateway`: the mock now, a real gateway later) or a module boundary needs one.
- Entities: Lombok `@Getter` and `@NoArgsConstructor(access = PROTECTED)`; no `@Data`, no setters; state changes through methods with a business meaning (`User.register`, later `changePin`). IDs use `GenerationType.UUID`. `created_at`/`updated_at` set in `@PrePersist`/`@PreUpdate`.
- `CHAR(n)` columns need `@JdbcTypeCode(SqlTypes.CHAR)` or schema validation fails. `SMALLINT` maps to `short`.
- Reference other aggregates by id (`RefreshToken.userId`), not `@ManyToOne`, unless navigation is really needed.
- DTOs are records. Records holding secrets (passwords, tokens, PINs) override `toString` to mask them.
- Inject `Clock` instead of calling `Instant.now()` in services, so tests can control time.
- Errors: throw `BusinessException(ErrorCode.X)`; never build error JSON by hand. Security 401/403 go through `SecurityProblemHandler` to `GlobalExceptionHandler` and include `WWW-Authenticate: Bearer` on 401.

**Auth behaviour**

- JWT claims: `iss = mini-wallet`, `sub` = user id, `role`, `iat`, `exp`. The `role` claim becomes the authority `ROLE_<role>`. Controllers read the user id with `@AuthenticationPrincipal Jwt` → `getSubject()`.
- Public endpoints: `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/payments/mock-gateway/callback`, `/actuator/health/**`, `/error`. `/admin/**` needs `ADMIN`. Everything else needs a token.
- Registration: email trimmed and lowercased; phone must match `^(0|84|\+84)[35789]\d{8}$` and is stored as `+84` + 9 digits; password 8–72 characters (BCrypt limit) with a letter and a digit. Duplicate checks run first, and a race is caught through the constraint names `users_email_key` / `users_phone_key`.
- Login: unknown email, wrong password and disabled account all return 401 `INVALID_CREDENTIALS` with an identical body; unknown emails still run a dummy BCrypt check to equalise timing.
- Refresh token: 32 random bytes from `SecureRandom`, Base64url; only the SHA-256 hex hash is stored. Refresh revokes the old token with a conditional `UPDATE ... WHERE revoked_at IS NULL` (only one concurrent request wins). Reusing a revoked token revokes all the user's tokens (`@Transactional(noRollbackFor = BusinessException.class)` keeps that revocation). Disabled users get `INVALID_TOKEN`. Logout needs an access token, ignores unknown or foreign tokens and always returns 204.

**Wallet behaviour**

- The `wallet` module is in `com.khoaphamlee.wallet.wallet`. `auth` calls `WalletService`; `wallet` never imports `auth`.
- `RegistrationService.register` saves the user, then calls `WalletService.createFor(userId)` in the same transaction. `createFor` uses `Propagation.MANDATORY`, so it fails outside a transaction, and returns nothing, so `auth` does not touch the `Wallet` entity. The call is outside the duplicate-user `catch` block.
- `GET /wallets/me` takes the user id only from the token. A locked wallet stays visible (BR-08). A user without a wallet (an admin created by hand, or a local user registered before #7) gets 404 `WALLET_NOT_FOUND`; a GET never creates a wallet. There is no backfill migration because nothing is deployed yet.
- `Wallet.version` is mapped with `@Version` for rare updates. Transfers (#13) still use pessimistic locks (ADR 0003).

**Ledger behaviour**

- The `ledger` module is in `com.khoaphamlee.wallet.ledger` and imports no other module. Callers use `LedgerService.record(transactionId, lines)` and never touch `LedgerEntry`. Like `createFor`, it uses `Propagation.MANDATORY`.
- Build lines with `LedgerLine.forCustomer(walletId, amount, balanceAfter)` or `LedgerLine.forSystem(walletId, amount)` (null `balance_after`, ADR 0005), not with the record constructor. The ledger does not look up the wallet type, so the caller must pick the right method. The caller also computes `balanceAfter` while it holds the wallet lock, and only records transactions that are `SUCCESS`.
- `record` checks what the schema cannot: at least two lines, and a zero sum using `Math.addExact`. Violations are bugs in our code, not client errors, so they throw `IllegalArgumentException` or `ArithmeticException` (500 and rollback), with no new `ErrorCode`. Zero amounts and repeated wallets are left to the database constraints.
- Insert-only: `LedgerEntryRepository` extends Spring Data's empty `Repository` and declares only `saveAll`; `LedgerEntry` is `@Immutable`. `LedgerEntryRepositoryTests` guards both. Nothing in the database blocks UPDATE or DELETE yet (the optional `REVOKE` in `docs/database.md`).

**Transaction and top-up behaviour**

- The `transaction` module (`com.khoaphamlee.wallet.transaction`) owns the `transactions` table, because both `payment` and `transfer` write to it. It imports only `common`. Callers get a `TransactionSummary`, never the `Transaction` entity. `TransactionService.createPendingTopup` uses `Propagation.MANDATORY`. `Transaction` and `PaymentOrder` do not map every column yet; map the rest when a feature needs them (#10: `failure_reason`, `completed_at`, `provider_ref`, `raw_callback`).
- `TopupService.create` is not `@Transactional`. It checks the amount and looks for an existing order, checks the wallet, creates the payment URL (a real gateway may need a network call), then uses `TransactionTemplate` for the two INSERTs only.
- Idempotency, database part only (Redis comes in #15): `IdempotencyKey.parse` (in `common.idempotency`) accepts only full UUIDs. The request hash is `SHA-256("TOPUP|" + amount)`; the prefix separates request types. The same key and amount return the existing order with 201 and its current status. Another amount returns 422 `IDEMPOTENCY_KEY_REUSED`. A race is caught as `DataIntegrityViolationException`, then the order is read again **after** the rollback; if there is none, the error is rethrown. Until #15, `DUPLICATE_REQUEST` is never returned and keys do not expire after 24 hours.
- `PaymentOrder` ids are chosen by the application (the payment URL contains them), so it implements `Persistable` to avoid a SELECT before the INSERT. `expiresAt` is cut to microseconds, the precision PostgreSQL stores.
- A locked wallet gets 403 `WALLET_LOCKED` when creating a top-up. The check takes no lock, so #10 must decide what happens when a wallet is locked after the order is created.
- `spring.jackson.deserialization.accept-float-as-int: false`: by default `10000.5` was read as `10000`. It is now a 400 in every request body.
- Reference code: `TX` + date in Vietnam (`yyMMdd`) + 10 random characters (50 bits), without I, L, O and U.
- The mock gateway is in `payment.mock`, only in profiles `local` and `demo` (`MockGatewayProfileTests` guards this). `prod` alone has no `PaymentGateway` bean, so the application does not start. The page `/mock-gateway/pay/{orderId}` is public and not in `openapi.yaml`. Its server, not the browser, signs the callback and sends it over HTTP. Its buttons always work, and `providerRef` is always `MOCK-<orderId>`, so duplicate and late callbacks can be tested by hand. The callback endpoint comes in #10, so until then the page shows HTTP 404.

**Tests**

- Integration tests: `@SpringBootTest` + `@Import(TestcontainersConfiguration.class)`. MockMvc is built by hand: `MockMvcBuilders.webAppContextSetup(context).addFilters(traceIdFilter).apply(springSecurity())` (not `@AutoConfigureMockMvc`).
- Tests share one database per Spring context, so test data must be unique: use `AuthTestData.randomEmail()` / `randomPhone()`.
- Concurrency tests start threads together with a `CountDownLatch` and assert exactly one winner.

**Process**

- Code, comments, commits, PRs, issues, README and new files in `docs/` are in English. Existing design docs (PRD, architecture, database, ADR 0001–0005) stay in Vietnamese.
- One branch per issue (`feat/...`, `fix/...`, `chore/...`, `docs/...`), Conventional Commits, PR with the template and `Closes #n`, squash merge.

## Bugs, failing tests, open items

- **Failing tests:** none known. All 101 tests passed locally with #9.
- **Known limitations (accepted):**
  - Access tokens cannot be revoked before they expire (15 minutes); logout only revokes the refresh token.
  - `POST /auth/register` reveals whether an email or phone is registered (409). Accepted for usability; mitigate with rate limiting (week 9).
  - If a second refresh with the same token arrives *after* the first one committed, it is treated as reuse and logs the user out everywhere.
- **Tech debt / housekeeping:**
  - `README.md` "Status" line is outdated (still says project setup in progress).
  - No root `.gitattributes`. The Windows checkout uses CRLF, the Mac and CI use LF; consider `* text=auto eol=lf` (then `git add --renormalize .`). Running git from a Linux shell on the Windows checkout shows every file as modified; use Windows git or `git -c core.autocrlf=true status`.
  - `@Column(unique = true)` on `User` is documentation only (schema comes from Flyway).
  - CI still runs `chmod +x mvnw`; harmless, remove once `mvnw` is committed with the executable bit.
  - Check that the GitHub Projects board is public.
  - `GET /users/me` (in `openapi.yaml`) is not implemented yet; planned with #11.
- **Environment notes:** two machines are used. Windows (`D:\Project\mini-wallet`): use `cmd` (`mvnw verify`) or PowerShell (`.\mvnw verify`). Mac (`~/mini-wallet`): `./mvnw verify`; its remote is `https://khoaphamlee@github.com/khoaphamlee/mini-wallet.git` with a personal fine-grained token, because the Keychain also holds a work GitHub account. Docker must be running for tests (OrbStack on the Mac).

## Next steps

1. After the #9 pull request is merged, start a branch from up-to-date `main`: `git checkout main && git pull && git checkout -b feat/topup-callback`.
2. Implement **#10**: the callback that credits the wallet, and the first caller of `LedgerService.record`. Read the acceptance criteria in the GitHub issue first. Check the signature with `MockGatewaySigner` (compare in constant time, `MessageDigest.isEqual`), and keep the endpoint in the `local` and `demo` profiles, because it belongs to the mock gateway.
3. Then #11 (week 6).
4. Housekeeping when convenient: update the README status, add `.gitattributes`.
5. After each issue: update this file (move the item to Done, add any new decision), and give the user a short Vietnamese summary of the concepts used (see CLAUDE.md).
