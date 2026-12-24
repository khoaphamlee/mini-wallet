# Runbook

What to do when something is wrong with the running application. Every alert has a section with its name, and the messages in Telegram link to it.

All commands run on the server, in the folder `deploy/`. They were tried on 2026-12-24 against a copy of the production stack, with the problems caused on purpose.

**Three rules**

1. **Look first, change later.** Save the logs first: `docker compose logs --no-log-prefix backend > incident.log`. A new version or a changed `.env` replaces the container, and its logs are gone. They contain user ids, so do not send them around.
2. **Never change `ledger_entries`, and never correct a balance before the cause is known.**
3. **Never run `docker compose down -v`.** It deletes the database.

## First look

```bash
docker compose ps -a --format 'table {{.Service}}\t{{.Status}}'
```

```bash
docker compose logs --no-log-prefix --since 1h backend | grep -E '"level":"(ERROR|WARN)"' | tail -20
```

The dashboard is at `/grafana/`. Times in the logs and in the database are UTC, which is 7 hours behind Vietnam.

A user who reports an error can give you the `traceId` of the answer. It finds everything that belongs to the request:

```bash
docker compose logs --no-log-prefix backend | grep 'TRACE_ID'
```

SQL commands below are for this shell. Type `BEGIN;` before every `UPDATE`, look at the number of rows, then type `COMMIT;` or `ROLLBACK;`.

```bash
docker compose exec postgres psql -U wallet_owner -d wallet
```

## What still works without...

| Stopped | What users notice | After it is back |
| --- | --- | --- |
| Redis | Nothing is lost. Requests with a limit take 1 to 2 seconds longer, and there are no rate limits | Works by itself |
| RabbitMQ | No emails. Transfers work | Waiting events are sent within seconds |
| Mail server | No emails. Transfers work | Emails that were given up must be sent again: [EmailsFailing](#emailsfailing) |
| PostgreSQL | Nothing works. Requests fail with 503 after 5 seconds | Works by itself within about 10 seconds |
| Backend | Nothing works, the page still loads | |

Start a stopped service with `docker compose start <service>`.

## Alerts

### ApplicationDown

The backend has not answered for 2 minutes, or PostgreSQL is down: without it the metrics cannot be read either.

1. Is PostgreSQL running? See [NoDatabaseConnection](#nodatabaseconnection).
2. Is the backend running, and was it stopped because it used too much memory? The second command prints `true` in that case.

```bash
docker compose ps -a backend
```

```bash
docker inspect --format '{{.State.OOMKilled}} restarts={{.RestartCount}}' $(docker compose ps -aq backend)
```

3. If it does not start, the last lines of its log say why. Often it is a missing setting, or PostgreSQL is not running.

```bash
docker compose logs --no-log-prefix --tail 50 backend
```

4. Did it start after a new version? Go back: [Return to an earlier version](#return-to-an-earlier-version).
5. Otherwise start it again. Docker restarts a program that ended, but not one that hangs.

```bash
docker compose restart backend
```

### NoDatabaseConnection

Requests waited 5 seconds for a database connection and got none. Users saw "Hệ thống đang bận" (the system is busy). Nothing was changed by these requests, so no money is at risk.

1. Is PostgreSQL running? If not, start it with `docker compose start postgres`. The backend finds it again by itself.

```bash
docker compose ps -a postgres
```

2. If it runs, look for what keeps it busy. The oldest transaction is first:

```sql
SELECT pid, now() - xact_start AS running, state, wait_event_type, left(query, 80) AS query
FROM pg_stat_activity WHERE usename = 'wallet_app' AND xact_start IS NOT NULL ORDER BY xact_start LIMIT 10;
```

3. A transaction that runs for minutes blocks others. End it with its `pid`. It is rolled back completely:

```sql
SELECT pg_terminate_backend(PID);
```

4. Many short ones mean too much traffic. The dashboard shows the requests per second and the connections in use.

If the alert ended by itself, PostgreSQL was away for a moment, for example during an update.

### ServerErrors

A request failed with a bug or a missing service. The user saw "Unexpected error".

```bash
docker compose logs --no-log-prefix --since 1h backend | grep '"message":"Unexpected error"' | tail -5
```

- `JDBCConnectionException`: PostgreSQL stopped in the middle of a request. See [NoDatabaseConnection](#nodatabaseconnection).
- `was hashed with another app.pin.key`: `PIN_KEY` in `.env` is wrong. Put the right one back and run `docker compose up -d backend`. If it is lost, see [`deploy/README.md`](../deploy/README.md).
- Anything else is a bug. Money is safe: a failed request is rolled back completely. Open an issue with the stack trace, without user data.

### ManyFailedLogins

Somebody may be guessing passwords. Each IP address can only try 5 times per minute.

```sql
SELECT ip, count(*), count(DISTINCT actor_id) AS accounts, max(created_at)
FROM audit_logs
WHERE action = 'LOGIN_FAILED' AND created_at > now() - interval '1 hour'
GROUP BY ip ORDER BY count(*) DESC LIMIT 10;
```

- **Many accounts from one address:** somebody tries a list of stolen passwords. Block the address in the firewall of the server.
- **One account:** did a login succeed afterwards? Then [end the sessions of the user](#end-the-sessions-of-a-user).

```sql
SELECT created_at, action, ip, metadata FROM audit_logs
WHERE actor_id = 'USER_ID' ORDER BY id DESC LIMIT 20;
```

### PinsLocked

Several PINs were locked. Whoever enters a PIN is already logged in, so the sessions may be stolen.

```sql
SELECT created_at, actor_id, ip FROM audit_logs
WHERE action = 'PIN_LOCKED' AND created_at > now() - interval '2 hours' ORDER BY id DESC;
```

- **The same address for several users:** end the sessions of these users.
- **Right after a new version or a changed `.env`:** the application may refuse correct PINs. See [Return to an earlier version](#return-to-an-earlier-version).

A PIN unlocks itself after 15 minutes.

### RefreshTokenReused

An old refresh token was used again. Either somebody stole it, or a browser sent it twice because of a bad connection. The application has already ended all sessions of the user, so nothing is urgent.

```sql
SELECT created_at, action, ip, user_agent FROM audit_logs
WHERE actor_id IN (SELECT actor_id FROM audit_logs WHERE action = 'REFRESH_TOKEN_REUSED' AND created_at > now() - interval '1 hour')
ORDER BY id DESC LIMIT 20;
```

Different addresses or browsers at the same time speak for a theft: tell the user to change the password. This alert is normal after you ended sessions with SQL.

### ReconciliationMismatch

**The most serious alert.** The nightly check found balances that do not match the ledger.

1. Find the wallets. The log of 02:00 lists the same ones, and also transactions.

```sql
SELECT w.id, w.balance, coalesce(sum(l.amount), 0) AS ledger
FROM wallets w LEFT JOIN ledger_entries l ON l.wallet_id = w.id
WHERE w.type = 'USER'
GROUP BY w.id HAVING w.balance <> coalesce(sum(l.amount), 0);
```

```bash
docker compose logs --no-log-prefix backend | grep 'Reconciliation'
```

2. Few wallets: [lock them](#lock-a-wallet), so that the money stays where it is. Many wallets: stop the backend with `docker compose stop backend`. Being offline is better than losing more money.
3. Look for the moment when it went wrong. `balance_after` must always be the previous one plus `amount`:

```sql
SELECT id, transaction_id, amount, balance_after, created_at
FROM ledger_entries WHERE wallet_id = 'WALLET_ID' ORDER BY id DESC LIMIT 20;
```

4. Did somebody change the database by hand? Did a new version start that day?
5. Correct the balance only when the cause is known and fixed. The ledger is right, the balance is only its sum. Write down what you changed and why.

The alert stays until the next check at 02:00, or until the backend starts again. So repeat the query of step 1: no rows means that it is solved.

### EventsWaiting

Events are not sent to RabbitMQ. Nothing is lost, but no emails are sent.

```bash
docker compose ps -a rabbitmq
```

```bash
docker compose logs --tail 30 rabbitmq
```

Start it again with `docker compose restart rabbitmq`. The waiting events are sent by themselves. If RabbitMQ runs, a full disk is a common reason: [Disk is full](#disk-is-full).

### EventsFailed

RabbitMQ refused an event several times. The log says why:

```bash
docker compose logs --no-log-prefix backend | grep 'Gave up'
```

`no queue for this event type` means that nobody handles this kind of event, which is a bug in the code. After it is fixed, send them again:

```sql
UPDATE outbox_events SET status = 'NEW', attempts = 0 WHERE status = 'FAILED';
```

### EmailsFailing

Is the mail server running? See `docker compose ps -a mailpit`. An email is tried 4 times within about a minute. Then its message is moved to the queue `.dead`:

```bash
docker compose exec rabbitmq rabbitmqctl -q list_queues name messages
```

When the mail server works again, send the events again that have no email yet. An event is never handled twice, so nobody gets a second email.

```sql
UPDATE outbox_events e SET status = 'NEW', attempts = 0
WHERE status = 'SENT' AND created_at > now() - interval '1 day'
  AND NOT EXISTS (SELECT FROM processed_events p WHERE p.event_id = e.id);
```

Their old copies in the queue `.dead` are not needed any more:

```bash
docker compose exec rabbitmq rabbitmqctl purge_queue notification.money-received.dead
```

## Tasks

### Return to an earlier version

Every merge to `main` publishes images with the full id of the commit. Write it into `.env` as `IMAGE_TAG`, then:

```bash
docker compose pull backend caddy
```

```bash
docker compose up -d --no-build --wait backend caddy
```

- **Never go back to a version from before commit `a2506dd` (24 December 2026).** Older versions do not know the new PIN hashes. They refuse every correct PIN and lock it after 5 attempts.
- Changes of the database are not undone. Read the migrations between the two versions first.
- The images only run on Intel and AMD processors (`amd64`), not on ARM.

### Lock a wallet

An admin does this through the API, so that the reason is in the audit log. A locked wallet can neither send nor receive money, but its owner can still log in and see it.

```bash
curl -X PATCH "$URL/api/v1/admin/wallets/WALLET_ID/status" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{"status": "LOCKED", "reason": "Reconciliation difference"}'
```

`"status": "ACTIVE"` unlocks it. The first admin is made in the database. That user must log in again:

```sql
UPDATE users SET role = 'ADMIN' WHERE email = 'EMAIL';
```

### End the sessions of a user

```sql
UPDATE refresh_tokens SET revoked_at = now() WHERE revoked_at IS NULL AND user_id = 'USER_ID';
```

To also stop new logins:

```sql
UPDATE users SET status = 'DISABLED' WHERE id = 'USER_ID';
```

An access token that already exists works for up to 15 more minutes. Lock the wallet too if money is in danger.

### Refund a late payment

A payment that arrives after the order expired, or for a locked wallet, is not added to the wallet:

```bash
docker compose logs --no-log-prefix backend | grep 'refund it manually'
```

The demo has no real money. With a real payment provider, refund the order in its own system.

### A secret was leaked

| Secret | What to do |
| --- | --- |
| `JWT_SECRET` | New value, `docker compose up -d backend`. Old access tokens stop working at once, and browsers get new ones by themselves |
| Telegram token | `/revoke` at `@BotFather`, then `./setup-telegram.sh` |
| `GRAFANA_PASSWORD`, `MAILPIT_PASSWORD` | New value, then `docker compose up -d` |
| `REDIS_PASSWORD`, `MOCK_GATEWAY_SECRET` | New value, then `docker compose up -d` |
| `APP_DB_PASSWORD`, `DB_OWNER_PASSWORD`, `RABBITMQ_PASSWORD` | Change it in PostgreSQL or RabbitMQ first, then in `.env`, then `docker compose up -d` |
| `PIN_KEY` | Do not change it: all PINs would stop working. The hashes are still protected by BCrypt, but if the database was stolen too, delete all PINs ([`deploy/README.md`](../deploy/README.md)) |

Create a new value with `openssl rand -hex 32`.

### Disk is full

```bash
df -h /
```

```bash
docker system df
```

Old images take the most space. This deletes the ones that no container uses, and asks first:

```bash
docker image prune -a
```

Never use `docker volume prune` or `docker system prune --volumes`: the database is in a volume.

## Afterwards

Write down for every serious incident: when it started and ended, what users noticed, the cause, and what will prevent it. An issue on GitHub is enough. If this page did not help, correct it.
