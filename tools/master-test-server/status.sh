#!/usr/bin/env bash
# State of the Flash master TEST deployment.
set -uo pipefail
cd "$(dirname "$0")"
. ./.env
echo "== containers =="
docker compose ps --format '{{.Service}}\t{{.State}}\t{{.Health}}'
echo "== public URL =="
echo "$FLASH_MASTER_PUBLIC_URL"
echo "== health (front door, loopback) =="
curl -fsS "http://127.0.0.1:${MASTER_PORT}/health" || echo "NOT ANSWERING"
echo
echo "== health (through the tunnel) =="
curl -fsS --max-time 15 "$FLASH_MASTER_PUBLIC_URL/health" || echo "NOT ANSWERING"
echo
echo "== master console =="
echo "From your PC:  ssh -N -L ${MASTER_ADMIN_PORT}:127.0.0.1:${MASTER_ADMIN_PORT} myserver"
echo "then open      http://127.0.0.1:${MASTER_ADMIN_PORT}/master/"
