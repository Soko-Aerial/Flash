#!/usr/bin/env bash
# Back up the Flash master TEST deployment (MASTER-MULTITENANT-PLAN §12.5, M8). Run it on the server, from ~/flash-master:
#
#   ./backup.sh            writes backups/<UTC>/ and prints its path
#
# What it writes, owner-only (umask 077):
#   globals.sql            pg_dumpall --globals-only: the roles (flash_master and one per organisation) with their
#                          password hashes, so it is as sensitive as the passwords themselves
#   <db>.dump              pg_dump -Fc of flash_master and of every flash_org_<id> database
#   orgs.txt               slug, status and database of every organisation, as the master's database lists them
#   data.tar.gz.enc        the master's data directory (every organisation's hub directory, listing key, delegate keys,
#                          data.key, join-links.key, logos) WITHOUT master.kek, encrypted with master.kek (AES-256-CBC, PBKDF2)
#   kek.txt                where the master key is and its SHA-256, to check that a restore uses the right key
#   SHA256SUMS             a checksum of every file above
#
# The master key (data/master.kek) is never in the backup. Keep one copy of master.kek apart from the backups (offline).
# Without master.kek, none of the private keys in data.tar.gz.enc (master-listing.pk8, hub delegate keys, data.key,
# join-links.key), organisation root keys, tenant DB passwords, mailbox payloads or admin TOTP seeds can be opened.
# Non-sealed metadata (slugs, device names/ids, audit rows) and role password hashes still live in the .dump files and
# globals.sql, so backups must remain private and owner-only. The databases are dumped while the master runs (pg_dump takes
# a consistent snapshot of each database); the data directory is read after them.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
PG=flash-master-postgres-1
[ "$(docker inspect -f '{{.State.Running}}' "$PG" 2>/dev/null)" = "true" ] || { echo "$PG is not running" >&2; exit 1; }

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT="backups/$STAMP"
TMP="$OUT.partial"
mkdir -p "$TMP"
trap 'rm -rf "$TMP"' ERR

docker exec "$PG" pg_dumpall -U postgres --globals-only > "$TMP/globals.sql"

DBS="$(docker exec "$PG" psql -U postgres -d postgres -Atc \
  "SELECT datname FROM pg_database WHERE datname = 'flash_master' OR datname ~ '^flash_org_[0-9]+$' ORDER BY datname")"
[ -n "$DBS" ] || { echo "no Flash databases found" >&2; exit 1; }
for db in $DBS; do
  docker exec "$PG" pg_dump -U postgres -Fc "$db" > "$TMP/$db.dump"
done

docker exec "$PG" psql -U postgres -d flash_master -At -F ' ' \
  -c "SELECT slug, status, db_name FROM master_orgs ORDER BY org_id" > "$TMP/orgs.txt"

# The data directory belongs to the master's account (root in the container), so it is read with sudo and encrypted
# directly into data.tar.gz.enc using base64(master.kek) on fd 3 (no plaintext *.pk8 or data.key written to the backup).
sudo bash -c '
  set -euo pipefail
  tar -C "$1" --exclude=./master.kek -czf - . | \
    openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -pass fd:3 -out "$2" 3< <(base64 "$1/master.kek" | tr -d "\n")
' _ "$(pwd)/data" "$(pwd)/$TMP/data.tar.gz.enc"
# sudo does not keep this script's umask: make the archive owner-only like the rest.
sudo chown "$(id -u):$(id -g)" "$TMP/data.tar.gz.enc"
chmod 600 "$TMP/data.tar.gz.enc"
{
  echo "location: $(pwd)/data/master.kek (never in a backup; keep one copy apart, offline)"
  echo "sha256: $(sudo sha256sum data/master.kek | cut -d' ' -f1)"
} > "$TMP/kek.txt"

(cd "$TMP" && sha256sum globals.sql ./*.dump orgs.txt data.tar.gz.enc kek.txt > SHA256SUMS)
mv "$TMP" "$OUT"
trap - ERR
echo "databases: $(echo "$DBS" | wc -l)  organisations: $(wc -l < "$OUT/orgs.txt")  size: $(du -sh "$OUT" | cut -f1)"
echo "$(pwd)/$OUT"
