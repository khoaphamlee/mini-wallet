# Security review

The application checked against the [OWASP Top 10:2025](https://owasp.org/Top10/2025/) on 2026-12-23, after the other issues of week 9. Update this page when a protection changes or a risk is closed.

"Shown by" names a test in `backend/src/test` or a file. Design details are in [architecture.md](architecture.md), section 6.

## Found and fixed in this review

| Problem | Fix |
| --- | --- |
| Spring Boot 4.1.2 ([CVE-2026-59414](https://osv.dev/vulnerability/GHSA-qrf8-rpgm-gx6r)) and its Tomcat 11.0.27 ([CVE-2026-118028](https://osv.dev/vulnerability/GHSA-hjgg-fgrg-v37h)) have known vulnerabilities. The application does not use the affected features (`EndpointRequest`, `PathRequest`, `RewriteValve`) | Spring Boot 4.1.4 with Tomcat 11.0.30 |
| With DEBUG logs of Spring on, the refused value of an invalid field was logged, which can be a password or a PIN. No profile turns this on | That logger stays at INFO (`application.yaml`) |
| `JwtProperties.toString()` contained the signing key. Nothing logged it | Masked |
| `docker compose` opened PostgreSQL, with a public password, and Redis, without one, to the whole local network | Both listen on `127.0.0.1` only |
| No `Content-Security-Policy` or `Referrer-Policy` | Added in `SecurityConfig` |
| CI did not limit its GitHub token itself; only a repository setting did | `permissions: contents: read` |
| The Maven wrapper did not check what it downloads | `distributionSha256Sum` |

## A01 Broken Access Control

- **Protection:** every endpoint needs a token unless `SecurityConfig` lists it as public; `/api/v1/admin/**` needs the role `ADMIN`. The user id always comes from the token, never from the request. Data of another user gives the same 404 as an unknown id.
- **Shown by:** `CrossAccessTests` covers every endpoint and fails when a new one is missing. `AdminWalletApiTests`, `SecurityConfigTests`.
- **Open risks:** an admin who loses the role keeps it until the access token expires (15 minutes). Any user can check whether a phone number is registered, 20 times per minute; the name is masked.

## A02 Security Misconfiguration

- **Protection:** production secrets come from environment variables, and the application does not start without them. The mock gateway only exists in the profiles `local` and `demo`. Actuator shows only `health` and `info`; in production also metrics, and all of it on port 8081, which is not published. CORS allows only the frontend. Errors never contain a stack trace.
- **Response headers:** `Content-Security-Policy`, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, `Cache-Control: no-store`, and `Strict-Transport-Security` on HTTPS. These are for the API. Caddy adds its own for the frontend (`frontend/Caddyfile`); its `Content-Security-Policy` only allows files from the same address. In production only Caddy can be reached from outside, and Redis has a password.
- **Shown by:** `SecurityHeadersTests`, `MockGatewayProfileTests`, `GlobalExceptionHandlerTests`, `application-prod.yaml`.
- **Open risks:** the production setup was only tried on a developer machine and in CI, not on a server yet ([khoaphamlee/mini-wallet#75](https://github.com/khoaphamlee/mini-wallet/issues/75)).

## A03 Software Supply Chain Failures

- **Protection:** Dependabot alerts and security updates are on, with weekly updates for Maven, npm and GitHub Actions. GitHub gets the complete list of Maven libraries, including those that Spring Boot brings along. npm packages are pinned with checksums in `package-lock.json`, and CI installs with `npm ci`. The Maven wrapper checks the checksum of Maven. The token of the CI jobs can only read the code; the CodeQL job can also upload its results. Only the job that sends the list of libraries can write, so it never runs for pull requests, and its action is pinned to a commit.
- **Shown by:** `.github/dependabot.yml`, `.github/workflows/`. On 2026-12-23, `npm audit` and a check of all 192 Maven libraries against [osv.dev](https://osv.dev) found nothing after the update.
- **Open risks:** The other GitHub Actions and the Docker images are pinned to a version tag, not to a checksum, so whoever controls the tag controls the content.

## A04 Cryptographic Failures

- **Protection:** passwords and PINs are hashed with BCrypt. PIN hashes also need a secret key that is not in the database, because 6 digits are quickly guessed ([ADR 0010](adr/0010-secret-key-for-pin-hashes.md)). Refresh tokens are 256 random bits, and only their hash is stored. JWTs are signed with HS256, and the application refuses a key shorter than 32 bytes. Signatures of callbacks are compared in constant time.
- **Shown by:** `RegistrationApiTests`, `UserPinTests`, `PinHasherTests`, `RefreshTokenServiceTests`, `JwtProperties`, `MockGatewaySigner`.
- **Open risks:** a PIN hash from before the key is replaced when its user enters the PIN the next time, and is weak until then. The key is on the same server as the application. HTTPS is switched on by the domain name in `deploy/.env` (#75 puts it on a server).

## A05 Injection

- **Protection:** all SQL uses parameters, including the two native queries. Request bodies are validated, and text fields refuse control characters. React escapes text, and the frontend never inserts HTML. Emails are plain text, because the note of a transfer is written by another user. The page of the mock gateway contains only ids, numbers and enum names.
- **Shown by:** `TransactionRepository`, `RegistrationApiTests`, `AdminWalletApiTests`, CodeQL on every pull request.
- **Open risks:** none known.

## A06 Insecure Design

- **Protection:** money moves only under row locks and in double entries. An idempotency key stops a second payment. Transfers have limits per transaction and per day. Login, registration, transfers and lookups have rate limits. Five wrong PINs lock the PIN for 15 minutes.
- **Shown by:** `ParallelTransfersTests`, `TransferConcurrencyTests`, `IdempotencyServiceTests`, `RateLimitApiTests`, `UserPinTests`.
- **Open risks:** the first PIN can be set with only an access token. Without Redis there are no rate limits (ADR 0008).

## A07 Authentication Failures

- **Protection:** an unknown email and a wrong password give the same answer after the same work. Access tokens live for 15 minutes. Refresh tokens work once; using an old one again ends all sessions of the user. The frontend keeps tokens in memory only.
- **Shown by:** `LoginApiTests`, `TokenRefreshApiTests`, `CrossAccessTests` (forged and expired tokens), `frontend/src/api/session.ts`.
- **Open risks:** no second factor and no check against leaked passwords. Registration tells whether an email or phone number is in use. An access token cannot be revoked before it expires.

## A08 Software or Data Integrity Failures

- **Protection:** a payment callback needs a valid HMAC signature and the right amount. Ledger entries are only inserted, never changed: in production the database user of the application has no right to do more ([ADR 0009](adr/0009-restricted-database-user.md)). Changes reach `main` only through a pull request with a green build. JSON is read into fixed record types only.
- **Shown by:** `MockCallbackApiTests`, `LedgerEntryRepositoryTests`, `ApplicationDatabaseUserTests`.
- **Open risks:** stolen credentials of the application can still add wrong ledger entries and change balances. The nightly reconciliation finds balances and transactions that do not match the ledger, but not a change that keeps all sums equal. Whoever has the credentials of the owner can change everything.

## A09 Security Logging and Alerting Failures

- **Protection:** logins, failed logins, reused refresh tokens, PIN changes, locked PINs and locked wallets are in `audit_logs`, where a trigger refuses changes. Every log line has the trace id that the client gets. Passwords, PINs, tokens and hashes are not logged (NFR-5).
- **Alerts:** many failed logins, several locked PINs, a reused refresh token, errors 500 and differences found by the reconciliation are sent to Telegram, without any user data. The dashboard needs a login.
- **Shown by:** `AuditLogTests`, `SecretsInLogsTests`, `deploy/monitoring/prometheus/alerts_test.yml`, `deploy/smoke_test.py`.
- **Open risks:** the monitoring runs on the same server as the application, so nobody is alerted if the whole server is down. Requests refused by a rate limit are not in the audit log.

## A10 Mishandling of Exceptional Conditions

- **Protection:** unexpected errors return 500 without details, and the transaction is rolled back. A lock that is not free after 3 seconds gives 503. If Redis is down, the database still stops double payments. A change that must be audited fails if the audit entry cannot be written.
- **Shown by:** `GlobalExceptionHandlerTests`, `TransferWithoutRedisTests`, `RegistrationTransactionTests`, `AdminWalletApiTests`.
- **Open risks:** none known.
