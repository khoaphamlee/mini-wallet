# Running the whole application

`compose.yaml` starts everything on one server: Caddy with the frontend, the backend, PostgreSQL, Redis, RabbitMQ and Mailpit. Only Caddy can be reached from outside.

It is a demo: the payment gateway is a mock, so anybody can top up without real money, and emails go to Mailpit instead of real mailboxes.

## On your own computer

Needs Docker. On Windows, run the script in Git Bash.

```bash
cd deploy
./create-env.sh http://localhost:8088
docker compose up -d --build --wait
```

Open http://localhost:8088. The emails are at http://localhost:8088/mail/, with the user `demo` and the `MAILPIT_PASSWORD` from `.env`.

`python smoke_test.py` checks the running application. It creates two users and moves money, so never run it on a server with real users.

`docker compose stop` stops everything and keeps the data. `docker compose down -v` also deletes the database.

## Settings

| Variable | Meaning |
| --- | --- |
| `PUBLIC_URL` | The address in the browser, for example `https://wallet.example.com` |
| `SITE_ADDRESS` | The same for Caddy. A domain without `http://` switches on HTTPS with an automatic certificate |
| `HTTP_PORT`, `HTTPS_PORT` | Ports on the host. Default: 80 and 443 |
| `IMAGE_TAG` | Which version to run: the commit on `main`. Default: `latest` |
| Others | Passwords and keys, created by `create-env.sh` |

PostgreSQL and RabbitMQ keep the passwords of their first start. Changing one in `.env` later is not enough: change it in the database too.
