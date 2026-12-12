#!/usr/bin/env bash
# Create a master administrator on the TEST server: ./admin-add.sh <username>. See admin_add.py.
set -euo pipefail
cd "$(dirname "$0")"
exec python3 admin_add.py "$@"
