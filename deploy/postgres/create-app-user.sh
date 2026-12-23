#!/bin/sh
# PostgreSQL runs this once, when it creates the database (/docker-entrypoint-initdb.d).
# It creates the user of the application. Migration V7 gives this user its rights.
set -e
: "${APP_DB_PASSWORD:?is not set}"

# psql puts the quotes around the password, so it may contain any character.
psql -v ON_ERROR_STOP=1 -v password="$APP_DB_PASSWORD" --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
CREATE ROLE wallet_app LOGIN PASSWORD :'password';
SQL
