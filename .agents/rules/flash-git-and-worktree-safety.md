---
description: Git worktree/sandbox safety, explicit staging, large log inspection, and no-build error status rules for the Flash repository.
---

# Flash Git, Worktree & Log Guardrails

1. **Never prune worktrees based on sandboxed `git worktree` output.**
   - Inside the terminal sandbox, external worktrees outside the workspace root (e.g., `../Flash.worktrees/*`, `E:/FlashWork/*`) are invisible to Git and falsely appear as `prunable` / "gitdir file points to non-existent location".
   - Never run `git worktree prune` from sandbox output. Verify branch checkout and worktree existence outside the sandbox first.

2. **Never run `git add .` or `git add -A`.**
   - Folders such as `.codex-attachments/` and `design/hub-v3/shots/` are intentionally untracked. Always stage explicit file or directory paths.

3. **Inspecting `logs/errors.md` (>1.2 MB).**
   - `read_file` rejects `logs/errors.md` as binary due to size. Use `git diff logs/errors.md`, `git grep`, or PowerShell `Get-Content -Tail` / `Select-String` instead.

4. **No-build fix status discipline.**
   - When the user explicitly asks to verify and fix code without running a Gradle build, respect that constraint, source-audit every edit carefully, and keep affected errors `OPEN` in `logs/progress.md` / `logs/handoff.md` with an explicit note that no build or test run was performed yet.
