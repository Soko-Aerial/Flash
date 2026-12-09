#!/usr/bin/env bash
# Bring up the Flash master TEST deployment and print its temporary public URL (MASTER-MULTITENANT-PLAN §12).
#
#   ./up.sh   create the secrets once, start PostgreSQL and the tunnel, write the tunnel URL into .env,
#             run master-init once, then start (or recreate) the master.
#
# Secrets are created here, on the server, owner-only, and never printed. A Cloudflare quick tunnel gets a NEW url every
# time it is recreated: invites and setup addresses issued before then stop working, so run this script again.
set -euo pipefail
cd "$(dirname "$0")"

if [ ! -f .env ]; then
  cat > .env <<ENV
MASTER_PORT=28443
MASTER_ADMIN_PORT=28444
MASTER_PG_PORT=25432
MASTER_TUNNEL_METRICS_PORT=28445
FLASH_MASTER_PUBLIC_URL=https://not-configured-yet.invalid
ENV
  chmod 600 .env
fi

# Database passwords: one copy per reader, each owner-only for the account that reads it (postgres:18-alpine runs as
# uid 70; the master runs as root and refuses a password file other accounts can read).
if [ ! -f secrets/postgres.password ]; then
  mkdir -p secrets && chmod 700 secrets
  head -c 32 /dev/urandom | base64 | tr -d '\n=/+' > secrets/postgres.password
  head -c 32 /dev/urandom | base64 | tr -d '\n=/+' > secrets/master-db.password
  cp secrets/master-db.password secrets/master-db.password.pg
  chmod 600 secrets/postgres.password secrets/master-db.password secrets/master-db.password.pg
  sudo chown 70:70 secrets/postgres.password secrets/master-db.password.pg
fi
mkdir -p ./data ./pgdata
chmod 700 ./data

echo "== postgres =="
docker compose up -d postgres
for _ in $(seq 1 30); do
  [ "$(docker inspect -f '{{.State.Health.Status}}' flash-master-postgres-1 2>/dev/null)" = "healthy" ] && break
  sleep 2
done

echo "== tunnel =="
docker compose up -d tunnel
echo "waiting for the temporary public URL ..."
URL=""
for _ in $(seq 1 45); do
  URL="$(docker compose logs --no-color tunnel 2>/dev/null | grep -oE 'https://[a-z0-9-]+\.trycloudflare\.com' | tail -1 || true)"
  [ -n "$URL" ] && break
  sleep 2
done
if [ -z "$URL" ]; then
  echo "ERROR: the tunnel printed no trycloudflare URL. Last log lines:" >&2
  docker compose logs --no-color --tail 30 tunnel >&2 || true
  exit 1
fi
sed -i "s#^FLASH_MASTER_PUBLIC_URL=.*#FLASH_MASTER_PUBLIC_URL=$URL#" .env

if [ ! -f data/master.kek ]; then
  echo "== master-init (once) =="
  docker compose run --rm --no-deps master master-init --data /data
fi

echo "== master =="
docker compose up -d --no-deps --force-recreate master

echo "waiting for the master to answer /health ..."
. ./.env
for _ in $(seq 1 45); do
  if curl -fsS -o /dev/null "http://127.0.0.1:${MASTER_PORT}/health" 2>/dev/null; then break; fi
  sleep 2
done

exec ./status.sh
