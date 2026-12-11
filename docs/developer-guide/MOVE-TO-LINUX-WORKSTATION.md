# Moving the Flash workstation from Windows to a Linux laptop

Written 2026-12-11, when the owner moved from the Windows 11 PC to a new Linux laptop. It records what was on the old PC on
that date, so nothing is left behind. Nothing here has been tried on the new laptop yet.

## 1. What lives only on the old PC

Git keeps the code. These things are **not** in git:

| What | Where on the Windows PC (2026-12-11) | Why it matters |
|---|---|---|
| **Release signing key** | `E:\FlashSigningBackup\flash-release.jks` and `keystore.properties` | Without it no Android update can be signed with the same key, so phones cannot upgrade in place. The working copy that `keystore.properties` names (`C:\Users\KaliOxygen\.flash-signing\`) **no longer exists**; the backup on E: is the only copy found. |
| `keystore.properties` | repo root of `Downloads\Flash` (git-ignored) | Holds the signing passwords. Edit `storeFile=` to the Linux path after copying. |
| Tavily search key | `Downloads\Flash\tools\.tavily_api_key` (git-ignored) | Used by `tools/tavily_search.py`. |
| SSH keys and config | `C:\Users\KaliOxygen\.ssh\` (`config`, `id_ed25519`, `myserver`, `server.pem`) | `ssh myserver` reaches the test hub and test master. Hosts in the config: `core`, `myserver`, `ec2`. |
| Claude Code memory and transcripts | `C:\Users\KaliOxygen\.claude\projects\C--Users-KaliOxygen-Downloads-Flash\` (~244 MB) | Session transcripts and the memory files. On Linux the folder name follows the new project path (e.g. `-home-<you>-Flash`), so copy the `memory/` folder into the new name. |
| Local-only git branches | about 70 branches with no upstream (`agent/*`, `feature/*`) | `git push` of one branch does not carry the rest. Use the bundle in §2. |
| Uncommitted work | `Flash-kmp` (118 files), `Flash.worktrees/session-export-transcript-review` (116), `E:\FlashWork\S2-server` (9), the two release worktrees under `E:\FlashWork` | Old experiments; decide before wiping the PC. Copy the folders if unsure. |
| Secrets on the test server | `~/flash-master/.env`, `~/flash-secrets/` on `myserver` | Stay on the server; nothing to move. |

Never commit any row of this table. Copy secrets over a USB stick or `scp`, not chat, email or a cloud drive.

## 2. Move every branch at once (git bundle)

On Windows, from `Downloads\Flash` (Git Bash):

```bash
git bundle create /e/flash-all-2026-12-11.bundle --all     # every branch, tag and worktree branch (~60 MB)
git bundle verify /e/flash-all-2026-12-11.bundle
```

On Linux:

```bash
git clone https://github.com/Soko-Aerial/Flash.git ~/Flash
cd ~/Flash
git fetch /path/to/flash-all-2026-12-11.bundle 'refs/heads/*:refs/heads/*'   # brings the local-only branches
git branch -a | wc -l
```

Worktrees are not in a bundle. Recreate only the ones still in use:

```bash
git worktree add ../Flash.worktrees/master-server  feature/master-server
git worktree add ../Flash.worktrees/test-infra     feature/test-infrastructure
git worktree add ../Flash.worktrees/internet-calls feature/internet-calls
```

Pushing the active branches to `origin` as well (owner's choice) gives a second copy:
`git push -u origin feature/master-server feature/test-infrastructure feature/internet-calls feature/telegram-audit-p1w2-p2`.

## 3. Build on Linux

- **JDK:** JBR 21 (the Windows script used `jetbrains_s_r_o_-21-amd64-windows.2`). Install a Linux JBR 21 or a Temurin 21
  and export `FLASH_JDK=/path/to/jdk`.
- **Android SDK:** install Android Studio for Linux (or the command-line tools), then write `local.properties`:
  `sdk.dir=/home/<you>/Android/Sdk`. `local.properties` is git-ignored.
- **Build lock:** `tools/flash-gradle.sh <gradle args>` is the Linux twin of `tools\flash-gradle.cmd` (AGENTS.md §36). It
  needs `flock` (package `util-linux`). It was syntax-checked on Windows only; run `tools/flash-gradle.sh --version` first.
- **`gradlew`:** if a clone loses the executable bit, `chmod +x gradlew tools/flash-gradle.sh`.
- **Line endings:** set `git config --global core.autocrlf input` on Linux. The repo already has LF files; Windows-created
  files with CRLF show up as whole-file diffs (seen in `03a406fe`'s log files).
- **adb:** `sudo apt install android-tools-adb` or use the SDK's `platform-tools`. Add a udev rule for USB debugging if the
  phones are not listed (`adb devices`).
- **Desktop app:** the Linux desktop build and packages live on the permanent `linux` branch (see AGENTS.md §29); the
  Windows-only parts (DPAPI-wrapped database key, Media Foundation video, MSI) do not apply.
- **Postgres for `:server:master` tests:** the tests start an embedded Postgres; on Linux it may need `libxml2` and a locale.
  If a test fails to start Postgres, record it in `logs/errors.md`.

## 4. Check the move

1. `git log --oneline -1 feature/master-server` shows `03a406fe` or later; the same for the other branches in `logs/handoff.md`.
2. `tools/flash-gradle.sh :server:calls:test` runs (it is the smallest module with new code).
3. `ssh myserver 'docker ps --format "{{.Names}}"'` lists `flash-master-*` and `flash-hub-*`.
4. `keytool -list -keystore ~/.flash-signing/flash-release.jks` asks for the password and lists one key.
5. Only then wipe the old PC.
