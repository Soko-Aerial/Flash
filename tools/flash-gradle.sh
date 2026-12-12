#!/usr/bin/env bash
# Linux/macOS twin of tools/flash-gradle.ps1 (AGENTS.md §36): runs Gradle under a machine-wide lock so parallel agents never
# build at the same time. Run it from your own worktree root:
#
#   tools/flash-gradle.sh <gradle args>
#
# Environment:
#   FLASH_GRADLE_WAIT_MINUTES  how long to wait for the lock before giving up with exit code 75 (default 45)
#   FLASH_JDK                  the JDK to build with (JBR 21); falls back to an existing JAVA_HOME
#   FLASH_GRADLE_LOCK          lock file (default: $XDG_RUNTIME_DIR/flash-gradle.lock, else /tmp/flash-gradle-$USER.lock)
#
# The lock is an flock(1) on a file, so it is released by the kernel when this script exits or is killed: a dead holder
# never blocks the next build (the same recovery as the abandoned mutex on Windows).
#
# Written 2026-12-11 on Windows for the owner's move to Linux; syntax-checked with `bash -n` only, NOT run on Linux yet.
set -u

wait_minutes="${FLASH_GRADLE_WAIT_MINUTES:-45}"
lock_file="${FLASH_GRADLE_LOCK:-${XDG_RUNTIME_DIR:-}/flash-gradle.lock}"
if [ -z "${XDG_RUNTIME_DIR:-}" ] && [ -z "${FLASH_GRADLE_LOCK:-}" ]; then
    lock_file="/tmp/flash-gradle-${USER:-user}.lock"
fi

if ! command -v flock >/dev/null 2>&1; then
    echo "[flash-gradle] flock not found (install util-linux)" >&2
    exit 1
fi
if [ ! -x ./gradlew ]; then
    echo "[flash-gradle] no executable ./gradlew in $(pwd): run this from your own worktree root (chmod +x gradlew if needed)" >&2
    exit 1
fi

if [ -n "${FLASH_JDK:-}" ]; then
    if [ ! -d "$FLASH_JDK" ]; then
        echo "[flash-gradle] FLASH_JDK=$FLASH_JDK does not exist" >&2
        exit 1
    fi
    export JAVA_HOME="$FLASH_JDK"
elif [ -z "${JAVA_HOME:-}" ]; then
    echo "[flash-gradle] set FLASH_JDK or JAVA_HOME to a JDK 21 (JBR 21 is what the Windows script uses)" >&2
    exit 1
fi

exec 9>"$lock_file"
echo "[flash-gradle] waiting for the build lock ($lock_file) as ${USER:-?} in $(pwd)"
start=$(date +%s)
if ! flock -w "$((wait_minutes * 60))" 9; then
    echo "[flash-gradle] gave up after ${wait_minutes} min: another agent is still building" >&2
    exit 75
fi
echo "[flash-gradle] lock acquired after $(( $(date +%s) - start ))s"

run_start=$(date +%s)
./gradlew "$@"
code=$?
echo "[flash-gradle] finished with exit code $code after $(( $(date +%s) - run_start ))s of running"
exit $code
