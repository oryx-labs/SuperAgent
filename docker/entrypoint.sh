#!/bin/sh
# Runs SuperAgent in the foreground (the container's main process), with its embedded Worker: the release's config/ overrides the jar's
# defaults, relative paths such as ./data resolve against /app, and the log goes to stdout as well as logs/.
#
# The image carries its own PostgreSQL, so `docker run` alone is a working install: on the first start the entrypoint
# makes the cluster, the `superagent` database and its account, then starts the server against it. Point
# SUPERAGENT_STORAGE_PG_URL at another database (or set SUPERAGENT_EMBEDDED_DB=0) to use that one instead.
set -e
cd /app
# "worker": this container is a Worker for a control plane elsewhere (SUPERAGENT_CONTROL_URL, SUPERAGENT_WORKER_TOKEN),
# not the server. Its credential is kept in /app/data/worker after the first start.
if [ "${1:-}" = worker ]; then
  shift
  # shellcheck disable=SC2086 # JAVA_OPTS is a list of options
  exec java $JAVA_OPTS -jar /app/libs/superagent-worker.jar --data-dir /app/data/worker \
    --name "${SUPERAGENT_WORKER_NAME:-$(hostname)}" --sandbox "${SUPERAGENT_SANDBOX_MODE:-auto}" "$@"
fi
export SUPERAGENT_WORKER_BINARY="${SUPERAGENT_WORKER_BINARY:-/app/libs/superagent-worker.jar}"

log() { echo "[entrypoint] $*"; }

runs_on_external_db() {
  [ -n "${SUPERAGENT_STORAGE_PG_URL:-}" ] || [ "${SUPERAGENT_EMBEDDED_DB:-1}" = "0" ]
}

# 32 hex characters from the kernel, no external tool needed.
random_hex() {
  od -An -N16 -tx1 /dev/urandom | tr -d ' \n'
}

# The embedded database: started before the server, stopped with it.
if ! runs_on_external_db; then
  PGBIN=/usr/lib/postgresql/16/bin
  DATADIR=/app/data/pg
  ENV_FILE=/app/data/pg.env
  mkdir -p "$DATADIR" /app/logs

  if [ ! -f "$ENV_FILE" ]; then
    # Generated once, kept with the data it belongs to; only this container can read it.
    umask 077
    printf 'PG_PASSWORD=%s\n' "$(random_hex)" > "$ENV_FILE"
  fi
  # shellcheck disable=SC1090 # a file this entrypoint wrote
  . "$ENV_FILE"
  : "${PG_PASSWORD:?no password in the embedded database password file}"

  if [ ! -f "$DATADIR/PG_VERSION" ]; then
    log "first start: making the database in $DATADIR"
    "$PGBIN/initdb" -D "$DATADIR" --username=postgres --auth-local=trust --auth-host=scram-sha-256 \
      --encoding=UTF8 --locale=C.UTF-8 > /app/logs/postgres-init.log 2>&1 \
      || { log "the database could not be initialized:"; tail -n 40 /app/logs/postgres-init.log; exit 1; }
  fi

  log "starting the database"
  "$PGBIN/pg_ctl" -D "$DATADIR" -l /app/logs/postgres.log \
    -o "-p 5432 -c listen_addresses=127.0.0.1 -c unix_socket_directories=$DATADIR" start -w -t 60 \
    || { log "the database did not come up:"; tail -n 40 /app/logs/postgres.log; exit 1; }

  stop_db() {
    "$PGBIN/pg_ctl" -D "$DATADIR" -m fast stop > /dev/null 2>&1 || true
  }

  # Idempotent: the role, the database and the extensions exist after the first start; later starts only confirm
  # them. The application role is not a superuser, so row-level security applies to it; the extensions are created
  # by the cluster's own superuser (postgres, socket-only).
  "$PGBIN/psql" -h "$DATADIR" -U postgres -d postgres -v ON_ERROR_STOP=1 > /dev/null <<SQL
DO \$\$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'superagent') THEN
    CREATE ROLE superagent LOGIN PASSWORD '${PG_PASSWORD}';
  ELSE
    ALTER ROLE superagent PASSWORD '${PG_PASSWORD}';
  END IF;
END
\$\$;
SQL
  if [ -z "$("$PGBIN/psql" -h "$DATADIR" -U postgres -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = 'superagent'")" ]; then
    "$PGBIN/psql" -h "$DATADIR" -U postgres -d postgres -v ON_ERROR_STOP=1 \
      -c "CREATE DATABASE superagent OWNER superagent" > /dev/null
  fi
  "$PGBIN/psql" -h "$DATADIR" -U postgres -d superagent -v ON_ERROR_STOP=1 > /dev/null <<'SQL'
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_bigm;
SQL

  export SUPERAGENT_STORAGE_PG_URL="${SUPERAGENT_STORAGE_PG_URL:-jdbc:postgresql://127.0.0.1:5432/superagent}"
  export SUPERAGENT_STORAGE_PG_USERNAME="${SUPERAGENT_STORAGE_PG_USERNAME:-superagent}"
  export SUPERAGENT_STORAGE_PG_PASSWORD="${SUPERAGENT_STORAGE_PG_PASSWORD:-$PG_PASSWORD}"

  stop_all() {
    log "stopping"
    [ -n "${APP_PID:-}" ] && kill -TERM "$APP_PID" 2>/dev/null || true
    [ -n "${APP_PID:-}" ] && wait "$APP_PID" 2>/dev/null || true
    stop_db
    exit 0
  }
  trap stop_all TERM INT
fi

# shellcheck disable=SC2086 # JAVA_OPTS is a list of options
java $JAVA_OPTS \
  -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/logs \
  -Dlogging.file.name=/app/logs/superagent.log \
  -jar /app/libs/superagent.jar \
  --spring.config.additional-location=optional:file:/app/config/ \
  "$@" &
APP_PID=$!

STATUS=0
wait "$APP_PID" || STATUS=$?
if ! runs_on_external_db; then
  log "the server stopped; stopping the database"
  stop_db
fi
exit "$STATUS"
