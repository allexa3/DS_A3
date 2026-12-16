#!/usr/bin/env bash
# Regenerates the five database dumps from the running Swarm stack (run after ./deploy.sh).
# Usage: ./docs/export-db-dumps.sh [stack-name]   (reads the DB names/users from .env)
set -e
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a
STACK="${1:-ems}"
# Swarm container names look like  <stack>_<service>.<slot>.<id>
dump() { # service user db file
  local c; c=$(docker ps -q -f "name=^${STACK}_$1\." | head -n1)
  [ -n "$c" ] || { echo "service $1 is not running on this node"; exit 1; }
  docker exec "$c" pg_dump -U "$2" "$3" > "$4"
}
dump auth-db       "$AUTH_DB_USER"       "$AUTH_DB_NAME"       docs/auth_db_dump.sql
dump user-db       "$USER_DB_USER"       "$USER_DB_NAME"       docs/user_db_dump.sql
dump device-db     "$DEVICE_DB_USER"     "$DEVICE_DB_NAME"     docs/device_db_dump.sql
dump monitoring-db "$MONITORING_DB_USER" "$MONITORING_DB_NAME" docs/monitoring_db_dump.sql
dump support-db    "$SUPPORT_DB_USER"    "$SUPPORT_DB_NAME"    docs/support_db_dump.sql
echo "Dumps written to docs/"
