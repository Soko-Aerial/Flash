#!/usr/bin/env bash
# Restore drill for the Flash master TEST deployment (MASTER-MULTITENANT-PLAN §12.5, M8). Run it on the server, from
# ~/flash-master:
#
#   ./restore-drill.sh backups/<UTC>          restore into a separate project, check it, then remove it
#   ./restore-drill.sh backups/<UTC> --keep   leave the drill running to look at it (remove it with the line it prints)
#
# The drill is its own compose project, flash-master-drill, in ~/flash-master-drill: its own PostgreSQL with its own
# volume, a master from the same build (app/, read-only), no tunnel and nothing published. Its master runs on a bridge
# network, so its loopback - and the organisation ports 20000 + 2 x id on it - are its own and never meet the live master's.
# It reads the live master key (data/master.kek, read-only) and the master role's password file: the backup holds neither.
#
# It passes when every checksum matches, the key is the one the backup names, the master refuses to start without the key
# and then starts healthy with it, the restored
# database lists the same organisations, and every active organisation answers GET /o/<slug>/api/v1/hub (which needs its
# root key and database password unsealed by the master key).
set -euo pipefail
cd "$(dirname "$0")"
BACKUP="${1:?usage: ./restore-drill.sh backups/<UTC> [--keep]}"
KEEP="${2:-}"
BACKUP="$(cd "$BACKUP" && pwd)"
LIVE="$(pwd)"
DRILL="$HOME/flash-master-drill"
PROJECT=flash-master-drill
DRILL_CREATED=""
DRILL_PASSED=""
fail() { echo "DRILL FAILED: $*" >&2; exit 1; }
cleanup() {
  if [ -n "$DRILL_CREATED" ] && { [ -z "$DRILL_PASSED" ] || [ "$KEEP" != "--keep" ]; }; then
    (cd "$DRILL" && docker compose down -v) >/dev/null 2>&1 || true
    cd "$LIVE"
    sudo rm -rf "${DRILL:?}" >/dev/null 2>&1 || true
    [ -n "$DRILL_PASSED" ] && echo "drill removed" || echo "drill cleaned up after failure" >&2
  fi
}
trap cleanup EXIT

echo "== checksums & key sealing =="
(cd "$BACKUP" && sha256sum -c --quiet SHA256SUMS) || fail "a checksum does not match"
[ ! -e "$BACKUP/data.tar.gz" ] || fail "backup contains unencrypted data.tar.gz (J1)"
[ -f "$BACKUP/data.tar.gz.enc" ] || fail "backup is missing encrypted data.tar.gz.enc"
if gzip -t "$BACKUP/data.tar.gz.enc" 2>/dev/null; then
  fail "data.tar.gz.enc is plaintext gzip, not encrypted"
fi
if find "$BACKUP" -type f \( -name '*.pk8' -o -name 'data.key' -o -name 'join-links.key' \) | grep -q .; then
  fail "backup contains plaintext private key or data.key files"
fi
want="$(sed -n 's/^sha256: //p' "$BACKUP/kek.txt")"
have="$(sudo sha256sum "$LIVE/data/master.kek" | cut -d' ' -f1)"
[ "$want" = "$have" ] || fail "data/master.kek is not the key this backup was made with"
echo "ok"

[ ! -e "$DRILL" ] || fail "$DRILL already exists: remove the earlier drill first (see the end of this script)"
umask 077
mkdir -p "$DRILL/data" "$DRILL/pgdata" "$DRILL/secrets"
DRILL_CREATED=yes
# PostgreSQL runs as uid 70 and must get into its volume (the live pgdata is 775 for the same reason); what it writes
# inside is its own and 700.
chmod 755 "$DRILL/pgdata"
head -c 32 /dev/urandom | base64 | tr -d '\n=/+' > "$DRILL/secrets/postgres.password"
sudo chown 70:70 "$DRILL/secrets/postgres.password"
sudo bash -c '
  set -euo pipefail
  openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -pass fd:3 -in "$1" 3< <(base64 "$2" | tr -d "\n") | \
    tar -C "$3" -xzf -
' _ "$BACKUP/data.tar.gz.enc" "$LIVE/data/master.kek" "$DRILL/data"

cat > "$DRILL/docker-compose.yml" <<YML
name: $PROJECT
services:
  postgres:
    image: postgres:18-alpine
    environment:
      POSTGRES_USER: "postgres"
      POSTGRES_PASSWORD_FILE: "/run/flash/postgres.password"
      POSTGRES_INITDB_ARGS: "--encoding=UTF8 --locale=C.UTF-8"
    volumes:
      - ./pgdata:/var/lib/postgresql
      - ./secrets/postgres.password:/run/flash/postgres.password:ro
      - $BACKUP:/backup:ro
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U postgres -d postgres"]
      interval: 5s
      timeout: 5s
      retries: 12
  master:
    image: eclipse-temurin:21.0.5_11-jre-alpine
    working_dir: /app
    entrypoint: [java, -Xmx768m, -XX:+ExitOnOutOfMemoryError, -XX:+UseG1GC, -XX:MaxMetaspaceSize=256m, -cp, "/app/lib/*", com.transfer.flash.server.MainKt]
    command: ["serve-master"]
    environment:
      FLASH_MASTER_DATA_DIR: "/data"
      FLASH_MASTER_PUBLIC_URL: "https://restore-drill.invalid"
      FLASH_MASTER_BIND: "127.0.0.1:28443"
      FLASH_MASTER_ADMIN_BIND: "127.0.0.1:28444"
      FLASH_DB_URL: "jdbc:postgresql://postgres:5432/flash_master"
      FLASH_DB_USER: "flash_master"
      FLASH_DB_PASSWORD_FILE: "/run/flash/db.password"
      FLASH_TENANT_POOL_SIZE: "3"
    volumes:
      - $LIVE/app:/app:ro
      - ./data:/data
      - $LIVE/secrets/master-db.password:/run/flash/db.password:ro
YML
# The master key is added by a second file, after the drill has seen the master refuse to start without it.
cat > "$DRILL/docker-compose.kek.yml" <<YML
services:
  master:
    volumes:
      - $LIVE/data/master.kek:/data/master.kek:ro
YML

cd "$DRILL"
echo "== postgres =="
docker compose up -d postgres
for _ in $(seq 1 30); do
  [ "$(docker inspect -f '{{.State.Health.Status}}' $PROJECT-postgres-1 2>/dev/null)" = "healthy" ] && break
  sleep 2
done
PG=$PROJECT-postgres-1
# The roles first (the live postgres role already exists here, so its line is the one expected error), then each database
# with its owner and its CONNECT grants (-C).
docker exec "$PG" psql -U postgres -d postgres -q -f /backup/globals.sql 2>&1 | grep -v 'role "postgres" already exists' || true
for dump in "$BACKUP"/*.dump; do
  docker exec "$PG" pg_restore -U postgres -C -d postgres --exit-on-error "/backup/$(basename "$dump")"
done
docker exec "$PG" psql -U postgres -d flash_master -At -F ' ' \
  -c "SELECT slug, status, db_name FROM master_orgs ORDER BY org_id" > orgs.restored
diff -u "$BACKUP/orgs.txt" orgs.restored || fail "the restored database lists other organisations"
echo "organisations: $(wc -l < orgs.restored), the same as the backup"

echo "== master without the key =="
set +e
nokey="$(timeout 180 docker compose run --rm --no-deps -T master 2>&1)"
code=$?
set -e
[ "$code" -ne 0 ] && [ "$code" -ne 124 ] || fail "the master did not refuse to start without master.kek (exit $code)"
echo "$nokey" | grep -q "master.kek is missing" || { echo "$nokey" | tail -20; fail "the refusal does not name the missing key"; }
echo "refused (exit $code): $(echo "$nokey" | grep -o '[^ ]*master.kek is missing[^.]*' | head -1)"

echo "== master =="
docker compose -f docker-compose.yml -f docker-compose.kek.yml up -d master
M=$PROJECT-master-1
healthy=""
for _ in $(seq 1 60); do
  docker exec "$M" wget -qO- http://127.0.0.1:28443/health >/dev/null 2>&1 && { healthy=yes; break; }
  sleep 2
done
[ -n "$healthy" ] || { docker compose logs --no-color --tail 80 master; fail "the drill master did not become healthy"; }
answered=0
while read -r slug status _; do
  [ "$status" = "active" ] || continue
  ok=""
  for _ in $(seq 1 30); do
    docker exec "$M" wget -qO- "http://127.0.0.1:28443/o/$slug/api/v1/hub" >/dev/null 2>&1 && { ok=yes; break; }
    sleep 2
  done
  [ -n "$ok" ] || { docker compose logs --no-color --tail 80 master; fail "organisation $slug does not answer"; }
  echo "  $slug answers"
  answered=$((answered + 1))
done < orgs.restored
DRILL_PASSED=yes
echo "DRILL PASSED: $answered active organisation(s) answer from the restored backup $(basename "$BACKUP")"

if [ "$KEEP" = "--keep" ]; then
  echo "kept; remove it with: (cd $DRILL && docker compose down -v) && sudo rm -rf $DRILL"
fi
