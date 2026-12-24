#!/bin/sh
# Alertmanager cannot read environment variables, so the Telegram settings go into files in memory.
set -eu
umask 077
printf %s "${TELEGRAM_BOT_TOKEN:-}" > /tmp/bot-token
printf %s "${TELEGRAM_CHAT_ID:-}" > /tmp/chat-id
config=/etc/alertmanager/alertmanager.yml

if [ -z "${TELEGRAM_BOT_TOKEN:-}" ] || [ -z "${TELEGRAM_CHAT_ID:-}" ]; then
    echo "Telegram is not set up (TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID). Alerts are only shown in Grafana." >&2
    sed 's/receiver: telegram/receiver: nobody/' "$config" > /tmp/alertmanager.yml
    config=/tmp/alertmanager.yml
fi
unset TELEGRAM_BOT_TOKEN TELEGRAM_CHAT_ID

# One server only, so no cluster port.
exec /bin/alertmanager --config.file="$config" --storage.path=/alertmanager --cluster.listen-address= \
    --web.external-url="$GRAFANA_URL" --web.route-prefix=/
