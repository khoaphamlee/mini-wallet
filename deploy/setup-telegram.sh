#!/bin/sh
# Connects the alerts to a Telegram bot and sends a test alert. Usage: ./setup-telegram.sh
# Asks for the token instead of taking it as an argument, so it is not in the history of the shell.
set -eu
cd "$(dirname "$0")"
api="${TELEGRAM_API:-https://api.telegram.org}"

[ -f .env ] || { echo "Run ./create-env.sh first." >&2; exit 1; }

printf 'Token from @BotFather (not shown while you type): '
if [ -t 0 ]; then
    trap 'stty echo' EXIT
    trap 'exit 1' INT TERM
    stty -echo
fi
read -r token
if [ -t 0 ]; then stty echo; fi
echo

case "$token" in
    *[!0-9A-Za-z:_-]* | '' | :* | *:) echo "This does not look like a token." >&2; exit 1 ;;
esac

# The token is part of the address. curl reads it from standard input, so it is not in the list of processes.
telegram() { printf 'url = "%s/bot%s/%s"\n' "$api" "$token" "$1" | curl -sS --max-time 20 -K -; }

bot=$(telegram getMe | sed -n 's/.*"username":"\([^"]*\)".*/\1/p')
[ -n "$bot" ] || { echo "Telegram does not accept this token." >&2; exit 1; }

# Anybody can write to a bot. The code makes sure that the alerts go to you.
code=$(openssl rand -hex 8)
echo "Open this link and press Start: https://t.me/$bot?start=$code"
printf 'Waiting'
chat=
tries=0
while [ -z "$chat" ]; do
    [ "$tries" -lt 60 ] || { echo; echo "No message arrived. Start again." >&2; exit 1; }
    tries=$((tries + 1))
    printf .
    sleep 3
    chat=$(telegram 'getUpdates?offset=-20' \
        | sed -n "s/.*\"chat\":{\"id\":\(-\{0,1\}[0-9]*\)[^}]*},\"date\":[0-9]*,\"text\":\"[^\"]*$code\".*/\1/p")
done
echo " found."

umask 077
new=$(mktemp .env.XXXXXX)
grep -v '^TELEGRAM_BOT_TOKEN=\|^TELEGRAM_CHAT_ID=' .env > "$new"
printf 'TELEGRAM_BOT_TOKEN=%s\nTELEGRAM_CHAT_ID=%s\n' "$token" "$chat" >> "$new"
mv "$new" .env
echo "Saved in deploy/.env."

if [ -z "$(docker compose ps -q --status running alertmanager)" ]; then
    echo "The application is not running. Start it with: docker compose up -d --build --wait"
    exit 0
fi
docker compose up -d --no-deps --wait alertmanager
docker compose exec -T alertmanager amtool alert add TestAlert severity=warning \
    --annotation='summary="This is only a test"' --alertmanager.url=http://localhost:9093
echo "A test alert arrives in about 15 seconds. If not: docker compose logs alertmanager"
