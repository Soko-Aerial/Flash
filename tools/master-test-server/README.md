# Flash master - TEST deployment on `myserver`

The master (many organisations, one front door at `/o/<slug>`) next to the test hub, never over it. This directory is
the record of what runs in `~/flash-master`. Steps, secrets, upgrade and rollback: `docs/deploy/MASTER-SERVER-DEPLOYMENT.md`.

- `./up.sh` — create the secrets once, start PostgreSQL and the tunnel, run `master-init` once, start the master.
- `./admin-add.sh <name>` — first master administrator; password and authenticator stay in `secrets/`.
- `python3 smoke.py <name> <slug> [<slug> ...]` — create organisations and check them through the public URL.
- `./status.sh` — state, public URL, health, console instructions.
- `./down.sh` — stop (data kept).
- `./backup.sh` — databases, roles and the data directory (never `master.kek`) into `backups/<UTC>/` with checksums.
- `./restore-drill.sh backups/<UTC>` — restore into a separate, temporary project and check every organisation answers.
- `python3 checks.py <name> <failing-slug> <simple-slug>` — server-only M8 checks (LOGO-02/03, MTEN-08); puts back what
  it changes. `fixtures/logo-with-gps.jpg` is its photo with made-up GPS data.
- `python3 join_checks.py <name> <slug>` — join-request checks (OJR-02/03/04/05/07/08) with simulated devices through the
  loopback front door; withdraws what it leaves waiting and puts both listing switches back.
