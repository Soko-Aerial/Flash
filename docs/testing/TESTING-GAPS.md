# Testing Gaps, Skips, and Risks

Tracks untested (`NONE`) and `WEAK` business rules ranked by risk, documented test skips / `@Ignore` entries, tool limits, and hardware/infrastructure needs.

Device and manual tests remain in [`TEST-BACKLOG.md`](TEST-BACKLOG.md); this document links to their IDs without duplicating them.

---

## 1. Risk-Ranked Rule Gaps (populated in Stage 1)

### P0 — Security or data loss

### P1 — Wrong state or wrong user message

### P2 — Cosmetic

---

## 2. Skipped / `@Ignore` Tests

Baseline measured on `7e7c9b9c` (2026-12-10, Windows 11 Pro):

| Task | Test | Reason / Cause |
|---|---|---|
| `:core:security:jvmTest` | `FileHubSealingKeyStoreTest.theKeyFileIsOwnerOnlyWhereTheFileSystemHasPosixModes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: not a POSIX file system`) |
| `:core:security:jvmTest` | `KeyFileVaultTest.master key file is owner-only on a POSIX file system and holds 32 bytes[jvm]` | Documented POSIX-only skip on Windows (`AssumptionViolatedException: needs POSIX permissions`) |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderKeyChangeInActiveConversation[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashHubWorkspaceRenderTest.renderWorkspaceStates[jvm]` | Opt-in render capture (`Set FLASH_HUB_RENDER_DIR to capture the Hub review matrix`) |
| `:desktop:jvmTest` | `FlashWorkspaceTabsRenderTest.renderTabs[jvm]` | Opt-in render capture (`Set FLASH_TABS_RENDER_DIR for the native review matrix`) |
| `:ui:platform-shims:jvmTest` | `WindowsVideoPlayerTest.packaged Media Foundation decodes seeks and pauses a local video[jvm]` | Opt-in local fixture (`Set FLASH_WINDOWS_VIDEO_FIXTURE to a local Windows H.264 clip of at least four seconds`) |

---

## 3. Tooling & Infrastructure Limits

---

## 4. Next Steps
