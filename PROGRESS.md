# Progress

Last updated: 2026-12-24, with release `v1.0.0`. Read together with [`SPEC.md`](SPEC.md) and [`CLAUDE.md`](CLAUDE.md).

**Status:** release `v1.0.0` contains everything that needs no server. Left are the parts of week 11 that are on hold (#75, #76) and a real message in Telegram (#74).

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
- [x] Week 5 — Wallet and ledger
  - [x] [#7] Create wallet on registration, `GET /wallets/me` (US-01, US-05) (PR #28)
  - [x] [#8] Ledger service: double-entry entries (NFR-7) (PR #29)
  - [x] [#9] Top-up: create payment order with mock gateway, migration `V2` adds `payment_orders` (US-06) (PR #31)
  - [x] [#10] Top-up: HMAC-signed callback credits the wallet (US-06) (PR #32)
- [x] Week 6 — Transfer
  - [x] [#11] Set and change transaction PIN (US-04), including `GET /users/me` (PR #33)
  - [x] [#12] Recipient lookup by phone (US-07) (PR #34)
  - [x] [#13] Transfer with ordered pessimistic locks (US-08) (PR #35)
  - [x] [#14] Transfer limits and business error codes (BR-04, BR-05, BR-11) (PR #36)
- [x] Week 7 — Idempotency and frontend
  - [x] [#15] Idempotency-Key with Redis (US-09), ADR 0007 (PR #37)
  - [x] [#16] Concurrency test: 100 parallel transfers (NFR-1) (PR #38)
  - [x] [#17] Frontend: project setup and login page (PR #39)
  - [x] [#18] Frontend: home and transfer screens (PR #40)
- [x] Week 8 — History and MVP release
  - [x] [#19] Transaction history API with filters and pagination (US-10) (PR #41)
  - [x] [#20] Frontend: transaction history screen and top-up flow (PR #42)
  - [x] [#21] Release `v0.1.0` (PR #43)

- [x] Week 9 — Security (GitHub milestone "Week 9 – Security")
  - [x] [#45] Rate limiting with Bucket4j on Redis (BR-14), ADR 0008 (PR #50)
  - [x] [#46] Audit log for logins and PIN changes (PR #51)
  - [x] [#47] Admin: view, lock and unlock wallets (US-11) (PR #52)
  - [x] [#48] Cross-access tests for every endpoint (NFR-6) (PR #53)
  - [x] [#49] OWASP Top 10 review and dependency scanning (PR #56)
  - [x] [#54] Hash the password outside the registration transaction (PR #64)
- [x] Week 10 — Events and reconciliation (GitHub milestone "Week 10 – Events and reconciliation")
  - [x] [#59] Expire unpaid top-ups after 15 minutes (BR-09) (PR #65)
  - [x] [#60] Nightly balance reconciliation (US-12) (PR #66)
  - [x] [#61] Outbox: save events with the money (PR #67)
  - [x] [#62] Outbox relay: publish events to RabbitMQ (PR #68)
  - [x] [#63] Email when money is received (PR #69)

- [x] Week 12 — Measure and polish: k6 load tests, runbook, README, demo GIF, release `v1.0.0`

### In progress

- [ ] Week 11 — Deployment and monitoring (GitHub milestone "Week 11 – Deployment and monitoring"). #55 is split over #71–#74
  - [x] [#70] Docker images for backend and frontend (PR #77)
  - [x] [#71] Metrics and JSON logs (NFR-8) (PR #78)
  - [x] [#72] Separate database users and audit log retention (PR #79)
  - [x] [#73] Production Compose file with Caddy and HTTPS (PR #80)
  - [ ] [#74] Prometheus, Grafana and alerts: done except for a real message in Telegram, which needs the user's bot (`deploy/README.md`)
  - [ ] [#75] Deploy to a VPS with automatic rollback (on hold)
  - [ ] [#76] Nightly database backups with a tested restore (on hold)

## Decisions made during implementation

These are settled and already in the code, but not written in `docs/` (or only partly).

**Stack and layout**

- Java 21, Spring Boot 4.2.1, Maven wrapper, PostgreSQL 17 (`postgres:17-alpine`), Redis 8 (`redis:8-alpine`), RabbitMQ 4 (`rabbitmq:4-alpine`, locally with the management page on port 15672). Testcontainers uses the same pinned images.
- Root package `com.khoaphamlee.wallet`; Maven project in `backend/`. Security lives in `common.security`, JWT in `auth.infra`, the shared `Clock` bean in `common.time`, `TraceIdFilter` in `common.web`.
- Migrations are split by when tables are needed: `V1` has only `users`, `wallets`, `transactions`, `ledger_entries`, `refresh_tokens` and seeds the `SYSTEM_TOPUP` wallet. `V2` adds `payment_orders` (#9), `V3` adds `audit_logs` (#46); `outbox_events` later. Never edit a migration that has run.
- Local PostgreSQL is published on port **5433**, not 5432, because a PostgreSQL installed on the Windows machine already uses 5432.
- The JVM runs in **UTC**: `TimeZone.setDefault` in `WalletApplication.main` and `-Duser.timezone=UTC` in the Surefire `argLine`. Reason: Windows reports `Asia/Saigon`, which PostgreSQL 17 rejects. When JaCoCo is added, the `argLine` must become `@{argLine} -Duser.timezone=UTC`.
- Profiles: `local` is the default (also used by tests and CI); `prod` reads secrets from environment variables (see SPEC.md §10). The local JWT secret in `application-local.yaml` is for development and tests only.

**Code conventions**

- No `Service` interface plus `ServiceImpl`. Add an interface only when there are two or more implementations (for example `PaymentGateway`: the mock now, a real gateway later) or a module boundary needs one.
- Entities: Lombok `@Getter` and `@NoArgsConstructor(access = PROTECTED)`; no `@Data`, no setters; state changes through methods with a business meaning (`User.register`, `User.changePin`). IDs use `GenerationType.UUID`. `created_at`/`updated_at` set in `@PrePersist`/`@PreUpdate`.
- `CHAR(n)` columns need `@JdbcTypeCode(SqlTypes.CHAR)` or schema validation fails. `SMALLINT` maps to `short`.
- Reference other aggregates by id (`RefreshToken.userId`), not `@ManyToOne`, unless navigation is really needed.
- DTOs are records. Records holding secrets (passwords, tokens, PINs) override `toString` to mask them.
- Inject `Clock` instead of calling `Instant.now()` in services, so tests can control time.
- Errors: throw `BusinessException(ErrorCode.X)`; never build error JSON by hand. Security 401/403 go through `SecurityProblemHandler` to `GlobalExceptionHandler` and include `WWW-Authenticate: Bearer` on 401.

**Production stack (#73)**

- `deploy/compose.yaml` is the whole application. `deploy/smoke_test.py` checks it from outside, in CI for every pull request (job `stack`). It creates users, so it must not run on the server.
- The callback of the mock gateway goes to `localhost` inside the container (`callback-base-url`). With the public address it would leave the server and come back, and fail with a certificate that Java does not trust.
- `create-env.sh` never replaces an existing `.env`: PostgreSQL and RabbitMQ keep the passwords of their first start.
- `/actuator` is not passed on by Caddy. The path shows the frontend.
- For #75: only give the domain an IPv4 address (A record). Docker would show all IPv6 clients to Caddy with one internal address, and they would share one rate limit.
- The job `backend` caches Maven libraries with `restore-keys`. `cache: maven` of setup-java starts from nothing after every change in `pom.xml`, and Maven Central then often answers 429.

**Database users (#72, ADR 0009)**

- A migration that creates a table must also `GRANT` rights to `wallet_app`, and `ApplicationDatabaseUserTests` lists which tables it may update. `DELETE` is not granted anywhere.
- Tests connect as `wallet_app` too. Use `DatabaseOwner` (in `PostgresConfiguration`) for test data that the application could not create, such as deleted rows.
- The local profile still uses the owner `wallet`, because the script that creates `wallet_app` only runs for a new database volume.
- `spring.task.scheduling.pool.size` is the number of jobs. Raise it with every new job.

**Metrics and logs (#71)**

- The list of metrics is in `docs/architecture.md` §8. `PrometheusEndpointTests` checks the names, because dashboards and alerts use them.
- Create a counter at startup and not at the first event. Prometheus does not see the first increase of a counter that did not exist before, so the first alert would be missed.
- Count with `AfterCommit.run` inside a transaction. Never use an id, email or phone number as a tag.
- Write the status in the SQL of the outbox metrics, not as a parameter: with a parameter PostgreSQL cannot use a partial index in a generic plan.
- `@ProductionTest` starts a real Tomcat with `application-prod.yaml`. It switches JSON logs off, because the log format belongs to the whole JVM. A new `${VARIABLE}` in that file must be added there.
- The deployment uses `/actuator/health/readiness` (PostgreSQL only), because `/actuator/health` is 503 while Redis is down.

**PIN hashes (ADR 0010)**

- Only `PinHasher` may create or compare a PIN hash. `PasswordEncoder` is for passwords.
- A hash made with another key is an error 500 and not a wrong PIN. Otherwise a wrong `PIN_KEY` would lock all users.
- `load-test/seed.sql` creates the same hashes in SQL. Change both together.

**Load tests (NFR-3, NFR-4)**

- Results are in `docs/performance.md`, the scripts in `load-test/`. Both targets are met since ADR 0010.
- The scripts sign their own access tokens and let 2,000 customers take turns, because of the limits of 5 logins and 10 transfers per minute.
- Repeat every measurement. A run right after an overloaded one is much slower, because the backend still has work left.

**Test coverage (NFR-9)**

- `./mvnw verify` fails if a package with services or domain code has less than 70% of its lines or branches covered. On 2026-12-24 it was 98% of the lines and 93% of the branches. The report is `backend/target/site/jacoco/index.html`.
- `lombok.config` makes JaCoCo leave out generated code. Otherwise unused getters would count as untested.
- 70% is a limit against untested packages, not a goal. Coverage shows which code ran, not whether a test would notice a bug.

**Monitoring (#74)**

- Alert rules live in Prometheus and not in Grafana, because `promtool` can test them. Every new rule needs a case in `alerts_test.yml`. Pull requests run these tests.
- The smoke test compares every metric name in the rules and the dashboard with what Prometheus knows. A wrong name causes no error, only an alert that never fires.
- `increase()` does not see the first error 500, because Spring creates that counter with the first error. `ServerErrors` handles this with `unless ... offset`.
- Alertmanager cannot read environment variables. `start.sh` writes the Telegram settings into files in memory, and sends nothing if they are empty.
- A request waits at most 5 seconds for a database connection, then gets 503 `SERVICE_BUSY`. The default of HikariCP is 30 seconds. The value is in milliseconds: HikariCP does not understand `5s`, and the application would not start.
- Every alert needs a section with its name in `docs/runbook.md`. The smoke test checks that, and the messages link to it.
- #75: an automatic rollback must never go back to before `a2506dd`, because older versions lock correct PINs. The published images are only for `amd64`, so an ARM server cannot run them.
- Grafana keeps nothing on disk. Its dashboard and data sources come from Git.
- CI uses ports 8088 and 8443, because port 443 was in use on the machines of GitHub on 2026-12-24.

**Docker images (#70)**

- The frontend image is Caddy with the built files. It also passes `/api` and `/mock-gateway` to the backend, so production needs no separate Nginx.
- Images are built for every pull request, but only published from `main` after `build` succeeded, by a job that is the only one with `packages: write`.
- `mvnw` needs `unzip` in the image. Without it, it downloads another archive of Maven, whose checksum differs from `distributionSha256Sum`.
- The frontend image starts TypeScript and Vite right after `npm ci`. npm does not report a failed download of their platform packages, and Docker would keep the broken layer.
- Dependabot must not move the base image to another major version of Java: the project stays on 21 (LTS).
- Both containers run as their own user, and the application cannot write to its own files.

**Security review (#49)**

- `docs/security.md` has the review, the open risks and what was fixed.
- Dependabot alerts and security updates are repository settings, not files. Dependabot opens its pull requests on Mondays, small updates together, major versions one by one.
- GitHub only reads the libraries named in `pom.xml`. `dependency-submission.yml` sends the complete list after each push to `main`; without it, Dependabot would not warn about Tomcat, for example.
- After a merge, look at the CodeQL alerts of `main` too. A pull request only shows alerts for the lines it changes. Two alerts were dismissed as false positives: CSRF protection is off, because the API uses a Bearer header and no cookies; and the page of the mock gateway prints only a UUID, numbers and enum names.
- `codeql.yml` and `dependency-submission.yml` only read the Maven cache that `ci.yml` saves. Path and key must be the same in all three.
- CodeQL is not a required check: the ruleset only requires `build`. Look at its result before merging.
- CodeQL watches a real build of the backend, because it does not see the code that Lombok generates otherwise. It does not scan the tests.
- When Maven is updated, `distributionSha256Sum` in `maven-wrapper.properties` must change too. Maven Central only has a SHA-512, so compute the SHA-256 after checking that one.

**Cross-access tests (#48)**

- `CrossAccessTests` compares its own list of endpoints with the ones Spring knows. A new endpoint fails the build until it is added there as open, admin only, or for users with an attack: a request that uses the ids, the phone number and the idempotency keys of another user.
- An attack passes only if it gets the expected status, no row of the victim changes, and the answer has none of the victim's data. The lookup of a recipient may repeat the phone number, because the sender typed it.

**Admin wallets (#47)**

- Module `admin` combines `wallet`, `auth` and `audit`, because `wallet` must not depend on `auth`.
- Locking takes the same row lock as a transfer, so no money moves once the lock is committed. Setting the status a wallet already has changes and logs nothing.
- System wallets give 404: they have no owner, and locking them would make no sense.
- Admins are created by hand in the database (README). There is no search for wallets and no admin screen; F12 does not ask for them.
- Jackson refuses numbers for enums (`fail-on-numbers-for-enums`). By default it read `{"status": 1}` as `LOCKED`.

**Audit log (#46)**

- Call `AuditService.record` inside the transaction of the action (`MANDATORY`). A method that records a failure and then throws needs `noRollbackFor = BusinessException.class`, like `LoginService.login` and `PinService`.
- If an entry cannot be saved, the action fails too. So nothing the client controls may break an entry: the user agent is cut to 300 characters and ignored if Spring Security refuses to read it. Otherwise a client could undo the counter of wrong PINs with a malformed header.
- Not logged on purpose: single wrong PINs, the email of a login for an unknown account, and requests refused by a rate limit.

**Rate limits (#45, ADR 0008)**

- A new limited endpoint needs a constant in `RateLimit` and `@RateLimited` on the controller method. `Scope.USER` only works on endpoints that need a token.
- Tests run without the limits (`src/test/resources/config/application.yaml`). `RateLimitApiTests`, `ClientIpTests` and `TransferWithoutRedisTests` turn them on. For a manual check with `spring-boot:test-run`, add `-Dspring-boot.run.arguments=--app.rate-limit.enabled=true`.
- Bucket4j has no module for Spring Data Redis, so `RateLimiter` passes it the native Lettuce connection. Check this when Lettuce or Bucket4j gets a new major version.
- Caddy is the only way to reach the port of the application (`deploy/compose.yaml`), and it replaces `X-Forwarded-For`.

**Auth behaviour**

- The password limit is 72 **bytes** (`@MaxUtf8Bytes`), because that is what BCrypt takes; `@Size` counts characters. Every text field that reaches PostgreSQL must refuse the NUL character, which it cannot store: `\\P{Cntrl}*` for names and notes.
- JWT claims: `iss = mini-wallet`, `sub` = user id, `role`, `iat`, `exp`. The `role` claim becomes the authority `ROLE_<role>`. Controllers read the user id with `@AuthenticationPrincipal Jwt` → `getSubject()`.
- Public endpoints: `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/payments/mock-gateway/callback`, `/actuator/health/**`, `/error`. `/admin/**` needs `ADMIN`. Everything else needs a token.
- Registration: email trimmed and lowercased; phone must match `^(0|84|\+84)[35789]\d{8}$` and is stored as `+84` + 9 digits; password 8–72 characters (BCrypt limit) with a letter and a digit. Duplicate checks run first, and a race is caught through the constraint names `users_email_key` / `users_phone_key`, compared with `ConstraintViolationException.getConstraintName()` and never with the message, which contains the email. `register` is not `@Transactional`: the password is hashed first, then `TransactionTemplate` covers only the two INSERTs (#54).
- Login: unknown email, wrong password and disabled account all return 401 `INVALID_CREDENTIALS` with an identical body; unknown emails still run a dummy BCrypt check to equalise timing.
- Refresh token: 32 random bytes from `SecureRandom`, Base64url; only the SHA-256 hex hash is stored. Refresh revokes the old token with a conditional `UPDATE ... WHERE revoked_at IS NULL` (only one concurrent request wins). Reusing a revoked token revokes all the user's tokens (`@Transactional(noRollbackFor = BusinessException.class)` keeps that revocation). Disabled users get `INVALID_TOKEN`. Logout needs an access token, ignores unknown or foreign tokens and always returns 204.

**PIN behaviour**

- `UserController` (in `auth.api`) serves `GET /users/me` and `PUT /users/me/pin`. If the token's user does not exist, both return 401 `INVALID_TOKEN`. No migration was needed: `V1` already has the PIN columns.
- `PinService.change` and `PinService.verify` share one counter of wrong PINs. The fifth wrong PIN in a row already returns `PIN_LOCKED`. While locked, the PIN is not compared, so even the correct one is refused, and new requests do not extend the lock. After the lock ends, the user gets five new attempts.
- If a PIN exists and `currentPin` is missing, the answer is 400 `VALIDATION_ERROR` and it is not counted. If there is no PIN, `currentPin` is ignored.
- The user row is locked (`findByIdForUpdate`) before the PIN is compared. Otherwise parallel requests would all read the same counter and get more than five guesses. `User` has no `@Version`, so any new code that updates a user must also use this lock, or it could overwrite the counter.
- `noRollbackFor = BusinessException.class` keeps the counter when a wrong PIN throws. `verify` also uses `REQUIRES_NEW`, so the counter survives a rollback in the caller.
- Always call `PinService.verify(userId, pin)` before opening a database transaction, as transfers do. Nested, it would hold two database connections.

**Recipient lookup behaviour**

- The `transfer` module (`com.khoaphamlee.wallet.transfer`) starts with `GET /recipients/lookup`. It calls `UserService.findActiveByPhone` in `auth`, which returns a `UserSummary` and never the `User` entity, and `WalletService.hasActiveWallet`.
- An unknown phone, a disabled user, and a missing or locked wallet give the same 404 `RECIPIENT_NOT_FOUND`, so a sender cannot learn that an account is locked. A number that is not a Vietnamese mobile number gives 400 `VALIDATION_ERROR`.
- In a query string an unencoded `+` means a space. `PhoneNumber.normalize` strips it, so `?phone=+849...` works as well as `%2B849...`.
- `NameMask` keeps the first and last word and masks the words between them (`NGUYEN V*** A`). With one or two words, the first is masked (`P*** Khoa`, `K***`), or the full name would be visible. Case and accents stay as registered.
- Looking up your own number works; only the transfer itself returns `SELF_TRANSFER_NOT_ALLOWED` (#13).
- The lookup takes no lock and is only a preview. The transfer checks both wallets again under the lock, where a locked recipient wallet returns 403 `WALLET_LOCKED`.

**Transfer behaviour**

- `TransferService.transfer` is not `@Transactional`. Order: amount range, valid phone, existing transfer with this key, PIN, recipient, not self, sender wallet. Then `TransactionTemplate` covers only `moveMoney`: both balances, the transaction row, the daily limit and two ledger entries.
- `WalletService.transfer` locks both wallets, smaller id first, and checks status and balance after that. Ids are compared as text, because `UUID.compareTo` is signed and gives a different order than PostgreSQL. It returns both balances for the ledger.
- Lock timeout: `SET lock_timeout = '3s'` on every connection (`connection-init-sql` in `application.yaml`), not the JPA hint from the first version of ADR 0003. It covers every lock wait, including foreign keys, the PIN check, top-up callbacks and Flyway migrations. `GlobalExceptionHandler` turns `PessimisticLockingFailureException` (timeout or deadlock) into 503 `SERVICE_BUSY`.
- A transfer is saved as `SUCCESS` or not at all; it is never `PENDING` or `FAILED`.
- Idempotency, database part (the Redis part is below): the hash is `SHA-256("TRANSFER|" + phone in +84 form + "|" + amount + "|" + note)`, without the PIN. After **any** business error inside the transaction, the service looks for an existing transfer with this key before it reports the error. Otherwise a double click that spends the whole balance would get `INSUFFICIENT_BALANCE` for a transfer that succeeded.
- A repeated request rebuilds the answer from saved data: `balanceAfter` comes from the ledger through `LedgerService.getBalanceAfter`, not from the current wallet balance.
- `WALLET_LOCKED` says in `detail` whether it is the sender's or the recipient's wallet. The acceptance criteria ask for this, so a sender who enters the PIN can learn that a recipient's wallet is locked; the lookup hides it. A disabled recipient gives `RECIPIENT_NOT_FOUND`.
- The note is stripped, a blank note becomes null, and control characters are refused (PostgreSQL cannot store `\0`).
- Limits are in `TransferPolicy`: 1,000 to 20,000,000 VND per transfer and 50,000,000 VND per day. The range is checked first, before any database query or PIN check.
- The daily total is read inside `moveMoney`, while the sender's wallet is locked and **after** the new row is inserted. The total therefore includes this transfer, and its own `created_at` decides the day, so there is no gap at midnight. Over the limit, the exception rolls everything back. `DAILY_LIMIT_EXCEEDED` says in `detail` how much is left today.
- Only `SUCCESS` transfers sent by this wallet count, from midnight to midnight in Vietnam (`VietnamTime` in `common.time`, also used by `ReferenceCode`). If balance and daily limit both fail, the client gets `INSUFFICIENT_BALANCE`.

**Idempotency behaviour (ADR 0007)**

- The controllers of top-ups and transfers call `IdempotencyService.execute` (in `common.idempotency`), which runs the service or replays the stored response. The services keep their own database check, so they are safe without Redis.
- `requestHash` in `TransferService` and `TopupService` is used by both layers. Change it in one place only.
- Redis down or not answering: the request runs, a WARN is logged, and there is no 409. `spring.data.redis.timeout` is 1 s, because the default is 60 s.
- Only the owner of a claim may complete or delete it (Lua scripts), in case a request takes longer than 60 s.
- A repeated top-up now returns the original response (`PENDING`), not the current status. The HTTP status is not stored, because both endpoints always answer 201.
- `/actuator/health` returns 503 while Redis is down, although transfers still work. `/actuator/health/readiness` stays 200.

**Wallet behaviour**

- The `wallet` module is in `com.khoaphamlee.wallet.wallet`. `auth` calls `WalletService`; `wallet` never imports `auth`.
- `RegistrationService.register` saves the user, then calls `WalletService.createFor(userId)` in the same `TransactionTemplate` block. `createFor` uses `Propagation.MANDATORY`, so it fails outside a transaction, and returns nothing, so `auth` does not touch the `Wallet` entity. The call is outside the duplicate-user `catch` block.
- `GET /wallets/me` takes the user id only from the token. A locked wallet stays visible (BR-08). A user without a wallet (an admin created by hand, or a local user registered before #7) gets 404 `WALLET_NOT_FOUND`; a GET never creates a wallet. There is no backfill migration because nothing is deployed yet.
- `Wallet.version` is mapped with `@Version` for rare updates. Balance changes use pessimistic locks instead (ADR 0003).

**Ledger behaviour**

- The `ledger` module is in `com.khoaphamlee.wallet.ledger` and imports no other module. Callers use `LedgerService.record(transactionId, lines)` and never touch `LedgerEntry`. Like `createFor`, it uses `Propagation.MANDATORY`.
- Build lines with `LedgerLine.forCustomer(walletId, amount, balanceAfter)` or `LedgerLine.forSystem(walletId, amount)` (null `balance_after`, ADR 0005), not with the record constructor. The ledger does not look up the wallet type, so the caller must pick the right method. The caller also computes `balanceAfter` while it holds the wallet lock, and only records transactions that are `SUCCESS`.
- `record` checks what the schema cannot: at least two lines, and a zero sum using `Math.addExact`. Violations are bugs in our code, not client errors, so they throw `IllegalArgumentException` or `ArithmeticException` (500 and rollback), with no new `ErrorCode`. Zero amounts and repeated wallets are left to the database constraints.
- Insert-only: `LedgerEntryRepository` extends Spring Data's empty `Repository` and declares only `saveAll`; `LedgerEntry` is `@Immutable`. `LedgerEntryRepositoryTests` guards both. Nothing in the database blocks UPDATE or DELETE yet (the optional `REVOKE` in `docs/database.md`).

**Transaction and top-up behaviour**

- The `transaction` module (`com.khoaphamlee.wallet.transaction`) owns the `transactions` table, because both `payment` and `transfer` write to it. It imports only `common`. Callers get a `TransactionSummary`, never the `Transaction` entity. `TransactionService.createPendingTopup` uses `Propagation.MANDATORY`. `succeed` and `fail` only accept a `PENDING` transaction (BR-07).
- `TopupService.create` is not `@Transactional`. It checks the amount and looks for an existing order, checks the wallet, creates the payment URL (a real gateway may need a network call), then uses `TransactionTemplate` for the two INSERTs only.
- Idempotency, database part (the Redis part is below): `IdempotencyKey.parse` (in `common.idempotency`) accepts only full UUIDs. The request hash is `SHA-256("TOPUP|" + amount)`; the prefix separates request types. At this layer, the same key and amount return the existing order with its current status. Another amount returns 422 `IDEMPOTENCY_KEY_REUSED`. A race is caught as `DataIntegrityViolationException`, then the order is read again **after** the rollback; if there is none, the error is rethrown. Keys in the database never expire, so a key is still recognised after its 24 hours in Redis.
- `PaymentOrder` ids are chosen by the application (the payment URL contains them), so it implements `Persistable` to avoid a SELECT before the INSERT. `expiresAt` is cut to microseconds, the precision PostgreSQL stores.
- A locked wallet gets 403 `WALLET_LOCKED` when creating a top-up. The check takes no lock; the callback checks again under the lock (see below).
- `spring.jackson.deserialization.accept-float-as-int: false`: by default `10000.5` was read as `10000`. It is now a 400 in every request body.
- Reference code: `TX` + date in Vietnam (`yyMMdd`) + 10 random characters (50 bits), without I, L, O and U.
- The mock gateway is in `payment.mock`, only in profiles `local` and `demo` (`MockGatewayProfileTests` guards this). `prod` alone has no `PaymentGateway` bean, so the application does not start. The page `/mock-gateway/pay/{orderId}` is public and not in `openapi.yaml`. Its server, not the browser, signs the callback and sends it over HTTP. Its buttons always work, and `providerRef` is always `MOCK-<orderId>`, so duplicate and late callbacks can be tested by hand.

**Payment callback behaviour**

- `MockCallbackController` (in `payment.mock`, same profiles) checks the signature first, in constant time, then calls `PaymentCallbackService.handle`, which any gateway can use. With an invalid signature, the answer is the same whether the order exists or not, and the WARN log contains only the order id, because other fields are untrusted text. Before adding a second gateway, also check that the callback comes from the order's `provider`.
- `handle` is one database transaction. Lock order: payment order, then the user's wallet. A repeated callback waits for the order lock, sees that the order is no longer `CREATED`, and gets 200. `SYSTEM_TOPUP` is never read, locked or updated: its id comes from the transaction. The ledger foreign key still takes a shared `FOR KEY SHARE` lock on its row, which top-ups can hold together.
- New error codes: 400 `INVALID_SIGNATURE` and `AMOUNT_MISMATCH`, 404 `PAYMENT_ORDER_NOT_FOUND`. Nothing is saved in these cases.
- An order past `expires_at` becomes `EXPIRED` and its transaction `FAILED` / `PAYMENT_EXPIRED`, even if the expiry job has not run yet. If the wallet was locked after the order was created, BR-08 wins: the order is `PAID`, the transaction is `FAILED` / `WALLET_LOCKED`, and nothing is credited. If the payment succeeded, both cases log a WARN that asks for a manual refund. To find these payments: `PAID` orders with a `FAILED` transaction, and `EXPIRED` orders whose `raw_callback` has status `SUCCESS`.
- `WalletService.creditIfActive` locks the wallet row and returns the new balance, or empty for a locked wallet. It does not throw in that case, because an exception would mark the caller's transaction as rollback-only. Do not load the same wallet earlier in the transaction: Hibernate could return that old copy. #13 must follow the same rule.
- The 3-second lock timeout (see "Transfer behaviour") also applies here: a callback that cannot get a lock returns 503, and the gateway can send it again.
- `raw_callback` keeps the callback that decided the result, including its signature. Ignored callbacks do not overwrite it. `UNIQUE (provider_ref)` stops one payment from paying two orders; that returns 500 and rolls everything back.

**Background jobs**

- `SchedulingConfig` turns on `@Scheduled`, unless `app.jobs.enabled` is `false`. Tests switch it off and call the jobs themselves. `SchedulingConfigTests` checks the schedules.
- `TopupExpiryJob` runs every minute, and once at startup. Every order has its own transaction and is locked like in a callback, so one broken order does not stop the others, and the order of job and callback does not matter.
- A successful payment for an order that the job already closed is saved with `recordLatePayment` and logs the same WARN as before, so the query for refunds above still finds it. Only the first one is saved. A failed payment after the job is ignored.
- `ReconciliationJob` runs at 02:00 Vietnam time. If the application is down at that moment, that night is skipped. It only reports: a person decides about a wrong balance. Alerts follow with the monitoring in week 11.
- Module `reconciliation` reads the tables of other modules with SQL, an exception to the module rules (see `docs/architecture.md`). Each check is one statement, so it sees one moment and a transfer in progress causes no false alarm.
- `spring.task.scheduling.pool.size` is the number of jobs. Raise it with every new job.
- `ReconciliationJobTests` has its own database, because other tests change balances directly.

**Events**

- `OutboxService.append` is `MANDATORY`, like `LedgerService.record`: money and event are saved together. If the event cannot be saved, the money does not move.
- The payload records `TransferSucceeded` and `TopupSucceeded` belong to the modules that publish them. Their field names and `TYPE` are a contract: add fields, never rename them.
- Events contain ids of users, not email, phone number or name. The note of a transfer is included.
- `OutboxRelay` publishes every 2 s in one database transaction that keeps the row locks (`SKIP LOCKED`). An event is `SENT` only after the confirm and if a queue took it: RabbitMQ also confirms a message that no queue wants. Only refused events count as failed attempts; an outage does not (ADR 0004).
- To publish a `FAILED` event again, set its `status` to `NEW` and `attempts` to 0.
- Spring Boot 4.2: the starter for RabbitMQ is `spring-boot-starter-rabbitmq`. `spring-boot-starter-amqp` no longer brings `RabbitTemplate`.
- RabbitMQ refuses to change the arguments of an existing queue. A change in `NotificationQueueConfig` needs a new queue name, or deleting the queue.
- RabbitMQ is left out of `/actuator/health`, because the API works without it. `wallet_outbox_oldest_waiting_seconds` shows when events pile up.
- `NotificationService` saves the event in `processed_events`, sends the email, then commits. The database connection is held while the mail server answers (at most 5 s per step), by one listener thread only.
- The email contains the recipient's own name, the masked name of the sender, and the note as plain text. Errors of the mail server are logged without their cause, because they repeat the address.
- A message is tried again after 2, 10 and 50 seconds, which blocks the messages behind it. A mail server that is down for longer sends messages to `notification.money-received.dead`. To send one again, set its outbox event back to `NEW`: it was not saved as processed.
- The demo sends no real emails, because addresses are not verified (#73). A real mail server needs verified addresses first, and `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` and STARTTLS.
- Only tests that import `RabbitMqConfiguration` start RabbitMQ. Listeners are off in tests; `NotificationTests` turns them on and reads the emails from Mailpit.

**Transaction history behaviour**

- Module `history` only reads. It combines `transaction`, `ledger`, `wallet` and `auth`, and reuses `Recipient` and `TransactionResponse` from `transfer`, so the masked name and the JSON are the same as after a transfer.
- One page is two queries joined with `UNION ALL`, one per index, and not `OR`. Measurements and known costs (counting, late pages) are in `docs/performance.md`.
- Order: `created_at DESC, id DESC`. The id only decides between rows with the same time, so no row is repeated or skipped between pages.
- `from` and `to` are whole days in Vietnam, both included. `from` after `to` is `VALIDATION_ERROR`. Dates before 2000 or after 9999-01-01 are moved to these limits, because PostgreSQL cannot store every date that Java can parse.
- Balances, wallets and users of a page are loaded with one query each, never one per row. A test compares the number of queries for 2 and 10 rows.
- A transaction between other users gives the same 404 as one that does not exist (NFR-6). A locked wallet keeps its history (BR-08).

**Frontend**

- `frontend/`: React 19, TypeScript, Vite, React Router, plain CSS, no state or UI library. Lint with oxlint (from the Vite template), tests with Vitest and Testing Library. Texts on the page are in Vietnamese; code and comments are in English.
- All API calls go through `request` in `src/api/client.ts`. It adds the token, refreshes it on 401 and throws `ApiError` with the backend's `code`. Texts are chosen by `code` in `errorMessages.ts`, never from `title` or `detail`.
- Tokens are only in a variable in `src/api/session.ts`, so reloading the page logs the user out (acceptance criterion of #17).
- Only one refresh runs at a time, and a late 401 uses the tokens that are already there. The backend treats a reused refresh token as theft and ends every session of the user. Only a 401 from the refresh ends the session in the browser; a 503 or network error does not.
- The app calls `/api` on its own origin. Vite passes it to `localhost:8080` in development; Caddy does it in production. The port must stay 5173, because the backend checks the `Origin` header against `app.cors.allowed-origins`.
- Forms use browser validation for simple rules. The backend decides the rest, and its `errors` list marks the wrong fields.
- `TransferPage` keeps all steps in one component, so the attempt survives going back. The idempotency key is created when the user confirms recipient, amount and note. It stays the same for retries, a wrong PIN, and the same content confirmed again; other content gets a new key.
- After `NETWORK_ERROR`, `DUPLICATE_REQUEST` or an unknown error, the money may already have been sent. The page then only offers "Thử lại" with the same key. Limitation: reloading the page there loses the key, so the user has to check the balance (from #20, the history).
- The amount ranges (BR-03, BR-04) are also checked in the browser (`src/money.ts`), so the user learns it before entering the PIN. `30.000` is read as 30,000; `30,5` or `1.5` is refused.
- `PinPage` sets the first PIN and changes it (US-04). No issue covered this screen, and without a PIN nobody can transfer. The home page offers a transfer only with a PIN and an active wallet.
- The balance is loaded when the home page opens; money received meanwhile shows up on the next visit.
- `HistoryPage` keeps filters and page in the address, with the same names as the API, and passes them on unchanged. The Back button then works between pages of the list. Times are always shown in Vietnam time (`src/time.ts`); the tests run in another time zone to check that.
- `TopupPage` opens the payment page in a new tab, because leaving the app loses the tokens in memory. It checks the result when the user comes back (`visibilitychange` or `focus`) or presses the button. Leaving the page is harmless: the order stays in the history as "Đang chờ".
- A top-up keeps its idempotency key for the same amount. After a failed payment there is a new key, because the old one would return the failed order.
- `useLoad` ignores answers that arrive after a newer request, so a slow page cannot replace the one the user asked for later.
- CI: the jobs `backend`, `frontend` and `stack` run in parallel. `build`, the only check that the ruleset requires, succeeds only if all of them do. It uses `if: always()`, because GitHub treats a skipped required check as passed.

**Tests**

- Integration tests: `@SpringBootTest` + `@Import(TestcontainersConfiguration.class)`. MockMvc is built by hand: `MockMvcBuilders.webAppContextSetup(context).addFilters(traceIdFilter).apply(springSecurity())` (not `@AutoConfigureMockMvc`).
- Tests share one database per Spring context, so test data must be unique: use `AuthTestData.randomEmail()` / `randomPhone()`.
- `ParallelTransfersTests` (NFR-1) sends 100 transfers at once through the whole API. It takes about 10 s, because the PIN check locks the user row while BCrypt runs, so one user's transfers pass that step one at a time. `TransferConcurrencyTests` covers single rules with 3 to 8 threads and calls `WalletService` directly where the PIN check would hide a missing wallet lock.
- `IdempotencyServiceTests` pauses Redis with `CLIENT PAUSE` to test timeouts. `TransferWithoutRedisTests` has a context without a Redis container and covers the database layer through HTTP.
- `ErrorCodeDocumentationTests` reads the error tables in `docs/architecture.md` and `SPEC.md` and compares codes and HTTP statuses with `ErrorCode`. Keep the table format `| codes | status |`.
- Concurrency tests start threads together with a `CountDownLatch` and assert exactly one winner.

**Process**

- Releases: set the version in `backend/pom.xml`, `frontend/package.json` and `docs/openapi.yaml`, add a section to `CHANGELOG.md`, merge the pull request, then tag the merged commit on `main` once its CI is green. The GitHub release uses the changelog section as notes.
- Code, comments, commits, PRs, issues, README and new files in `docs/` are in English. Existing design docs (PRD, architecture, database, ADR 0001–0005) stay in Vietnamese.
- One branch per issue (`feat/...`, `fix/...`, `chore/...`, `docs/...`), Conventional Commits, PR with the template and `Closes #n`, squash merge.

## Bugs, failing tests, open items

- **Failing tests:** none known. All 425 backend tests passed with #73, and all 62 frontend tests with #20.
- **Known limitations (accepted):**
  - Access tokens cannot be revoked before they expire (15 minutes); logout only revokes the refresh token. This also applies to the role: an admin who loses it keeps admin access until the token expires.
  - `POST /auth/register` reveals whether an email or phone is registered (409). Accepted for usability; limited to 5 requests per minute per IP (#45).
  - Any logged-in user can look up phone numbers one by one and see which are registered. Masked names limit what they learn, and the lookup is limited to 20 per minute per user (#45).
  - Setting the **first** PIN needs only an access token (US-04 does not ask for the password), so a stolen token could set it. Changing a PIN needs the current one. There is no "forgot PIN" flow.
  - If a second refresh with the same token arrives *after* the first one committed, it is treated as reuse and logs the user out everywhere.
- **Tech debt / housekeeping:**
  - `@Column(unique = true)` on `User` is documentation only (schema comes from Flyway).
  - Check that the GitHub Projects board is public.
- **Environment notes:** two machines are used. Windows (`D:\Project\mini-wallet`): use `cmd` (`mvnw verify`) or PowerShell (`.\mvnw verify`). Mac (`~/mini-wallet`): `./mvnw verify`; its remote is `https://khoaphamlee@github.com/khoaphamlee/mini-wallet.git` with a personal fine-grained token, because the Keychain also holds a work GitHub account. Docker must be running for tests (OrbStack on the Mac).

## Next steps

1. Decided on 2026-12-24: everything that is free comes first. #75 and #76 are on hold, because they need a VPS, a domain and a storage for backups.
2. #74: the user creates a Telegram bot and runs `deploy/setup-telegram.sh`, which sends a test alert. Then close #74 and #55.
3. Finish the release if `gh release view v1.0.0` finds nothing: when CI on `main` is green, tag that commit `v1.0.0` and create the GitHub release with the text from `CHANGELOG.md`. The deployment will be `v1.1.0`.
4. After each issue: update this file (move the item to Done, add any new decision), and give the user a short Vietnamese summary of the concepts used (see CLAUDE.md).
