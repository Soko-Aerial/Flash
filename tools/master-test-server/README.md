# Flash master - TEST deployment on `myserver`

The master (many organisations, one front door at `/o/<slug>`) next to the test hub, never over it. This directory is
the record of what runs in `~/flash-master`. Steps, secrets, upgrade and rollback: `docs/deploy/MASTER-SERVER-DEPLOYMENT.md`.

- `./up.sh` — create the secrets once, start PostgreSQL and the tunnel, run `master-init` once, start the master.
- `./admin-add.sh <name>` — first master administrator; password and authenticator stay in `secrets/`.
- `python3 smoke.py <name> <slug> [<slug> ...]` — create organisations and check them through the public URL.
- `./status.sh` — state, public URL, health, console instructions.
- `./down.sh` — stop (data kept).
