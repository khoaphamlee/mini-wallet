#!/bin/sh
# Creates deploy/.env with new random secrets.
# Usage: ./create-env.sh https://wallet.example.com
#        ./create-env.sh http://localhost:8088      (to try it on your own computer)
set -eu
cd "$(dirname "$0")"

url="${1:?"usage: $0 <public URL>"}"
case "$url" in
    https://*/* | http://*/* | *' '*) echo "The URL must have no path: $url" >&2; exit 1 ;;
    https://*:*) echo "HTTPS always uses port 443: $url" >&2; exit 1 ;;
    https://?*) site="${url#https://}"; http_port=80 ;;
    http://*:*) site="${url%:*}"; http_port="${url##*:}" ;;
    http://?*) site="$url"; http_port=80 ;;
    *) echo "Must start with https:// or http://: $url" >&2; exit 1 ;;
esac

# The databases keep the passwords of their first start, so new ones would lock the application out.
if [ -e .env ]; then
    echo "deploy/.env already exists. Not changed." >&2
    exit 1
fi

secret() { openssl rand -hex 32; }

umask 077 # only this user can read the file
cat > .env <<END
# Secrets. Never commit this file. It cannot be created again: keep a copy in a password manager.
PUBLIC_URL=$url
SITE_ADDRESS=$site
HTTP_PORT=$http_port

DB_OWNER_PASSWORD=$(secret)
APP_DB_PASSWORD=$(secret)
REDIS_PASSWORD=$(secret)
RABBITMQ_PASSWORD=$(secret)
JWT_SECRET=$(secret)
# Part of every PIN hash. If it is lost or changed, no PIN works any more.
PIN_KEY=$(secret)
MOCK_GATEWAY_SECRET=$(secret)

# Login for /mail/. The user is "demo".
MAILPIT_PASSWORD=$(openssl rand -hex 12)

# Login for /grafana/. The user is "admin".
GRAFANA_PASSWORD=$(openssl rand -hex 12)

# Alerts to Telegram, see README.md. Without them the alerts are only shown in Grafana.
TELEGRAM_BOT_TOKEN=
TELEGRAM_CHAT_ID=
END
echo "Created deploy/.env for $url"
