# Running the whole application

`compose.yaml` starts everything on one server: Caddy with the frontend, the backend, PostgreSQL, Redis, RabbitMQ, Mailpit, and Prometheus with Alertmanager and Grafana for monitoring. Only Caddy can be reached from outside.

It is a demo: the payment gateway is a mock, so anybody can top up without real money, and emails go to Mailpit instead of real mailboxes.

## On your own computer

Needs Docker. On Windows, run the script in Git Bash.

```bash
cd deploy
./create-env.sh http://localhost:8088
docker compose up -d --build --wait
```

Open http://localhost:8088. The emails are at http://localhost:8088/mail/, with the user `demo` and the `MAILPIT_PASSWORD` from `.env`.

`python smoke_test.py` checks the running application. It creates three users, moves money and causes an alert, so never run it on a server with real users.

`docker compose stop` stops everything and keeps the data. `docker compose down -v` also deletes the database.

## Monitoring

The dashboard is at `/grafana/`, with the user `admin` and the `GRAFANA_PASSWORD` from `.env`. Alerting in its menu shows the alerts and can silence them for a while. Dashboard and rules are files in `monitoring/`: changes in the browser are lost.

| Alert | When |
| --- | --- |
| `ApplicationDown` | The backend has not answered for 2 minutes |
| `NoDatabaseConnection` | A request got no database connection within 5 seconds |
| `ServerErrors` | An answer had status 500 |
| `ManyFailedLogins` | More than 20 failed logins in 10 minutes |
| `PinsLocked` | 3 or more PINs locked in one hour |
| `RefreshTokenReused` | An old refresh token was used again, so it may be stolen |
| `ReconciliationMismatch` | Balances and ledger do not match |
| `EventsWaiting` | An event has been waiting for RabbitMQ for more than 5 minutes |
| `EventsFailed` | An event was given up |
| `EmailsFailing` | 4 or more failed attempts to send an email in 15 minutes |

What to do about each of them is in the [runbook](../docs/runbook.md). These alerts run on the same server. If the whole server is down, nobody is told.

### Alerts to Telegram

1. In Telegram, send `/newbot` to `@BotFather`. It gives you the token of the new bot. Whoever has the token controls the bot: treat it like a password, and never send it in a chat or an email. If that happened, `/revoke` gives you a new one.
2. Run the script below. It asks for the token, shows a link where you press Start, saves both settings in `.env` and sends a test alert:

```bash
./setup-telegram.sh
```

To send another test later:

```bash
docker compose exec alertmanager amtool alert add TestAlert severity=warning --annotation='summary="This is only a test"' --alertmanager.url=http://localhost:9093
```

If nothing arrives, `docker compose logs alertmanager` shows the answer of Telegram.

## Settings

| Variable | Meaning |
| --- | --- |
| `PUBLIC_URL` | The address in the browser, for example `https://wallet.example.com` |
| `SITE_ADDRESS` | The same for Caddy. A domain without `http://` switches on HTTPS with an automatic certificate |
| `HTTP_PORT`, `HTTPS_PORT` | Ports on the host. Default: 80 and 443 |
| `IMAGE_TAG` | Which version to run: the commit on `main`. Default: `latest` |
| `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` | Where alerts go, set by `setup-telegram.sh`. Empty: alerts are only shown in Grafana |
| Others | Passwords and keys, created by `create-env.sh` |

An older `.env` needs new lines: `GRAFANA_PASSWORD=` with a password of your choice, and `PIN_KEY=` with the output of `openssl rand -hex 32`.

**Never change `PIN_KEY`, and keep a copy outside the server.** It is part of every PIN hash. If it is lost, no PIN works any more: every transfer answers 500, and the log says "was hashed with another app.pin.key". The only way out is to delete all PINs, so that the users set new ones:

```bash
docker compose exec postgres psql -U wallet_owner -d wallet -c "UPDATE users SET pin_hash = NULL, pin_failed_attempts = 0, pin_locked_until = NULL"
```

PostgreSQL and RabbitMQ keep the passwords of their first start. Changing one in `.env` later is not enough: change it in the database too.
