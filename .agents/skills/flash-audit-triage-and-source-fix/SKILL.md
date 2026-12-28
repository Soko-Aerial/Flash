---
name: flash-audit-triage-and-source-fix
description: >-
  Use when triaging or fixing bugs documented in docs/audit/ review reports or
  when applying source-verified fixes across Flash's Android, Desktop, and KMP
  modules (especially when the user asks not to run a Gradle build).
---

# Flash Audit Triage & Source-Verified Fix Workflow

## 1. Re-Verify Against Current HEAD
- Audit reports often reference an older commit. Check `git log --oneline <audit-commit>..HEAD` and read every target source file before proposing or applying edits.
- Classify each finding before editing:
  - **Actionable code defect:** confirmed in current source with a clear fix.
  - **Capture-only field observation:** explicitly requires two-endpoint/device logs before tuning timers, caps, or reconnect behavior (do not guess fixes).
  - **Owner-decision UX change:** behavior currently pinned by an explicit unit test (flag clearly or update both implementation and test once approved).

## 2. Flash No-Build Compile-Safety Checklist
Run these source checks on every edited file before finishing:
1. **`explicitApi()` in `:core:*` modules:** Every `public` declaration in KMP modules (`:core:common`, `:core:security`, `:core:enterprise`, `:core:engine`, `:core:transfer`, `:core:messaging`, `:core:persistence`, `:core:swarm`, `:core:calling`) must have an explicit visibility modifier and explicit return type. Prefer default methods on shared interfaces (`EnterpriseTrustStore`, `TransferStore`) so existing test fakes keep compiling.
2. **Same-named Domain vs. UI types in `:app`:** Check file imports carefully. For example, `MainActivity.kt` imports `com.transfer.flash.ui.transfers.FlashTransferState`, while `transfers.activeTransfers` holds `com.transfer.flash.core.transfer.model.FlashTransferState`.
3. **Avoid Room schema migrations unless strictly required:** Prefer existing tables/columns or preference/properties stores (`EnterpriseTrustStore`, `outboxDao` prefixed rows, `transfers` tombstone rows) when fixing bugs without running Room schema export.
4. **Check source-text-inspecting and contract tests:** Grep `src/test`, `src/jvmTest`, `src/commonTest`, and `src/androidHostTest` for modified symbols and files (e.g., `FlashBackgroundServiceNotificationTest` asserts exact code structure in `FlashBackgroundService.kt`; `SignedGroupsTest` asserts exact banner trigger conditions).
5. **Check `@FlashInternalApi` opt-ins and unused variables/imports** across every modified file.
6. **Vendored `third_party/webrtc-kmp/` edits:** Add the Apache-2.0 §4(b) header comment on modified files and append a row to `third_party/webrtc-kmp/MODIFICATIONS.md`.

## 3. Umbrella Finding Accounting & Logging
- For multi-part findings (e.g., `ERROR-1108` spanning Android notifications, Swarm engine, Transfers UI, and Windows toasts), account for every sub-item explicitly in the summary so partial fixes are never mistaken for complete ones.
- Record all changes in `logs/progress.md` and `logs/handoff.md`, explicitly noting when no Gradle build/test suite was run and keeping error statuses `OPEN` until verified.
