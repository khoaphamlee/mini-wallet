#!/bin/sh
# Load tests against a separate copy of the production stack, with its own database.
# Usage: ./run.sh transfer 200 [60s]     NFR-3, 200 requests per second
#        ./run.sh history 50 [60s]       NFR-4
#        ./run.sh stop                   deletes the copy and its data
set -eu
cd "$(dirname "$0")"
usage="usage: $0 transfer|history <requests per second> [duration], or: $0 stop"
compose() { docker compose -p mini-wallet-load --env-file .env -f ../deploy/compose.yaml "$@"; }
sql() { compose exec -T postgres psql -U wallet_owner -d wallet -q -v ON_ERROR_STOP=1 "$@"; }

case "${1:-}" in
    transfer | history) rate="${2:?"$usage"}" ;;
    stop) ;;
    *) echo "$usage" >&2; exit 1 ;;
esac

if [ ! -f .env ]; then
    secret() { openssl rand -hex 32; }
    umask 077
    # k6 is in the same network as Caddy and uses its name as the address.
    cat > .env <<END
PUBLIC_URL=http://caddy
SITE_ADDRESS=http://caddy
HTTP_PORT=18080
HTTPS_PORT=18443
IMAGE_TAG=load-test
DB_OWNER_PASSWORD=$(secret)
APP_DB_PASSWORD=$(secret)
REDIS_PASSWORD=$(secret)
RABBITMQ_PASSWORD=$(secret)
JWT_SECRET=$(secret)
PIN_KEY=$(secret)
MOCK_GATEWAY_SECRET=$(secret)
MAILPIT_PASSWORD=$(secret)
GRAFANA_PASSWORD=$(secret)
END
fi

if [ "$1" = stop ]; then
    compose down -v
    rm -f .env
    exit 0
fi

compose up -d --build --wait caddy mailpit
if [ "$(sql -Atc "SELECT count(*) FROM users")" = 0 ]; then
    echo "Creating 5,000 customers and 500,000 transactions..."
    sql -v pin_key="$(sed -n 's/^PIN_KEY=//p' .env)" < seed.sql
fi

status=0
docker run --rm --network mini-wallet-load_web -v "$PWD:/scripts:ro" \
    -e JWT_SECRET="$(sed -n 's/^JWT_SECRET=//p' .env)" -e RATE="$rate" -e DURATION="${3:-60s}" \
    grafana/k6:2.4.0 run --quiet "/scripts/$1.js" || status=$?

# A fast answer is worth nothing if the money is wrong.
sql -At <<'END'
SELECT 'Sum of the ledger (must be 0): ' || sum(amount) FROM ledger_entries;
SELECT 'Wallets with a wrong balance (must be 0): ' || count(*) FROM wallets w
WHERE type = 'USER' AND balance <> (SELECT coalesce(sum(amount), 0) FROM ledger_entries WHERE wallet_id = w.id);
END
exit "$status"
