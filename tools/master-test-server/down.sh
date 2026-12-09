#!/usr/bin/env bash
# Stop the Flash master TEST deployment. Data, keys and secrets are kept; the test hub is not touched.
set -euo pipefail
cd "$(dirname "$0")"
docker compose stop master tunnel postgres
