# Telegram-fix stream: chat folders, albums and message-list motion

Branch `agent/tg-chat` (from `6dbd613a`), worktree `E:/FlashWork/tg-chat`. Date 2026-12-01.
Area: commits d1db2615, b67dc9b5, 0785b4a5, 644adc77; ADR-376, ADR-378, ADR-379.

## Commits

| sha | subject |
|---|---|
| `a0106952` | fix(chat): keep folder selection across recreation and stop the sheet losing rapid edits |
| `1d1eae8d` | fix(chat): merge album reactions by person, target clicked tiles and keep album keys stable |
| `3c095dd7` | fix(chat): per-conversation geometry, draw-phase overlays and the list behind the chrome |
| (this commit) | docs(chat): telegram-fix chat fragment and component docs |

## Verification

- `a0106952` (folders) **was verified** before the stop instruction:
  `tools\flash-gradle.ps1 :ui:chat:jvmTest --tests *Folder* :app:compileDebugKotlin :desktop:compileKotlinJvm -q`
  exited 0. JUnit XML: FlashChatFolderBarWiringTest 5/5, FlashChatFolderCodecTest 16/16,
  FlashChatFolderFixesTest 15/15, FlashChatFolderMathTest 16/16. All passed, 0 failed.
  Note: `tools/flash-gradle.ps1` defaults to a JBR path under `C:\Users\KaliOxygen\.gradle\jdks`, which
  does not exist on this machine (Gradle home is `E:\AndroidDev\Gradle`). The run used
  `FLASH_JDK=E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2`.
- `1d1eae8d` and `3c095dd7`: **NOT RUN, OWED.** The owner told the coordinator to stop all Gradle
  builds and tests. A run of `:ui:chat:jvmTest :app:compileDebugKotlin :desktop:compileKotlinJvm` was in
  progress and was stopped before it finished. The code has never been compiled. Brace and parenthesis
  counts balance in every edited file; nothing else was checked.
  Owed gate: `:ui:chat:jvmTest :ui:chat:testAndroidHostTest :app:compileDebugKotlin :desktop:compileKotlinJvm`
  (plus `:app:lintDebug`).
- No device was used.

## Per-finding status

| # | Finding | Status |
|---|---|---|
| 1 | Android forgets the custom folder on recreation | FIXED and verified (`a0106952`, ERROR-1087) |
| 2 | Album merged reaction count and toggle disagree | FIXED, not compiled (`1d1eae8d`, ERROR-1089) |
| 3 | Desktop right-click on an album tile targets the newest photo | FIXED, not compiled (`1d1eae8d`, ERROR-1090) |
| 4 | Folder sheet echo guard loses rapid edits | FIXED and verified (`a0106952`, ERROR-1088) |
| 5 | Multi-photo bounds drop the tile index | FIXED, not compiled (`1d1eae8d` grids + `3c095dd7` `FlashChatGeometry`) |
| 6 | Album key changes on head deletion or prepend; entrance replays | FIXED, not compiled (`1d1eae8d` keyer, `3c095dd7` list, ERROR-1091) |
| 7 | Pending photos of one batch should form an album with per-tile progress | PARTIAL (see below) |
| 8 | Morph and flight overlays read per-frame state in the content scope | FIXED, not compiled (`3c095dd7`) |
| 9 | Flight targets: member-level, cleared on dispose or scroll-out, bounded, per conversation | FIXED, not compiled (`3c095dd7`) |
| 10 | Search inside a folder: "Searching in Work · Search all" | FIXED and verified (`a0106952`) |
| — | Album swipe-to-reply | DONE, not compiled (`1d1eae8d`; replies to the newest photo) |
| — | Duplicate-name check on New folder and rename | DONE and verified (`a0106952`) |
| — | Prune deleted chats; chooser includes archived members | DONE and verified (`a0106952`) |
| — | encodeOrNull refusal reverts the draft and shows a message | DONE and verified (`a0106952`) |
| — | Source-text tests replaced by behavioural tests | PARTIAL. New behavioural suites: FlashChatFolderFixesTest, FlashAlbumFixesTest, FlashChatGeometryTest. The source-scan tests that pinned the old wiring (FlashChatFolderBarWiringTest, FlashMotionWiringTest, FlashAlbumWiringSourceTest) were updated to the new call sites, and each points to the behavioural test that now covers the rule. No assertion was dropped. One deliberate behaviour change: `FlashAlbumMathTest` now expects a **pending** photo to be album-eligible (finding 7). |
| — | List draws behind the translucent header and composer | DONE, not compiled (`3c095dd7`). `innerPadding` is passed as `chromePadding`, added to the list's content padding and to the new-messages pill, and applied to the empty state. IME handling is unchanged (ERROR-009). The DT-05 anchors use lazy keys and are unaffected. |
| — | Polish: sliding and stretching tab indicator, rolling unread badges, direction-aware row slide | DONE and verified to compile (`a0106952`) |
| — | Polish: folder pager swipe | NOT BUILT. Needs an owner decision (see below). |
| — | Polish: spring entrance, animateItem placement, delete collapse | DONE, not compiled. The spring entrance is in `3c095dd7`. Placement and fade-out already came from `flashAnimateItem`. |
| — | Polish: album tile cross-fade | DONE, not compiled (`1d1eae8d`, `FlashImageRevealMath`) |
| — | Polish: send morph in the draw phase only | DONE, not compiled (`3c095dd7`) |
| — | Polish: reaction chip pop with rolling digits | NOT BUILT. `FlashReactionsDock` lives outside the files assigned to me. |

### Finding 7 (partial)
The repository projects an outgoing photo as an image tile only once its transfer reaches
`Downloaded` (`RealFlashChatRepository.applyAttachmentWithLive`, `renderable`). Until then it renders as a
file card.

What was done in the UI:
- Pending photos now fold.
- The album shows the least-advanced member's status, so a pending photo keeps the clock icon.
- Failed photos still split off, so their retry stays reachable.

Not done: true immediate album formation with per-tile upload progress. It needs a `:core:messaging`
projection change, an outgoing photo with a local path plus progress fields on
`FlashImageAttachmentUi`, which is outside this task's files.

### Owner decision needed: folder pager swipe
Android chat rows already use a horizontal `SwipeToDismissBox` to archive. A horizontal folder pager on
the same surface would conflict with it. Options:
- (a) swipe only on the folder bar;
- (b) move archive to long-press;
- (c) keep tabs only.

The tabs, the sliding indicator and the direction-aware row slide are the current substitute.

### Note for the video agent (FlashMediaViewer)
`FlashConversationScreen` now holds `chatGeometry = remember(conversationId) { FlashChatGeometry() }`.

- For the current page's thumbnail, call `chatGeometry.boundsForImage(item.image.id)`.
- Every tile in every grid shape registers its bounds. Album members register under
  `tile(memberId, 0)` and their image id.
- The bounds are dropped when the row scrolls out, so a null result means "no thumbnail on screen":
  fall back to a fade.
- `onImageBounds(messageOrMemberId, bounds)` keeps its shape. Tile 0 reports under the message id, and
  every tile also reports under its image id. A multi-photo message's tiles no longer overwrite each other.
- The viewer still receives only `originBounds`. Passing a `(imageId) -> Rect?` lookup to the viewer is
  the video agent's call to add.

## ERROR entries (for `logs/errors.md`)

### ERROR-1087 — Android forgets the selected custom chat folder on recreation
- **Date:** 2026-12-01
- **Area:** Chat list / folders (ADR-376)
- **Symptoms:** After rotation or process recreation, the chat list returned to "All" even though a
  custom folder had been selected.
- **Environment:** Android host; found by code review. No device was used.
- **Root cause:** `MainActivity` collected `store.chatFolders` with `initialValue = ""`. The first frame
  therefore saw an empty folder list. The reset effect in `FlashChatListScreen` treated "not loaded yet"
  as "folder deleted" and cleared the saved selection.
- **Failed attempts:** None.
- **Working fix:**
  - `MainActivity` now collects with `initialValue = null` and passes `foldersLoaded`.
  - `FlashChatFolderMath.shouldResetSelection` resets only after loading and only when the folder really
    does not resolve.
- **Verification:** `FlashChatFolderFixesTest` (3 tests) passed on `:ui:chat:jvmTest`. The app compiled.
  Device check TGFIX-CHAT-01 is owed.
- **Related files:**
  - `app/.../MainActivity.kt`
  - `ui/chat/.../FlashChatFolder.kt`
  - `ui/chat/.../FlashChatListScreen.kt`
- **Status:** OPEN until TGFIX-CHAT-01 passes.

### ERROR-1088 — Rapid edits in the folder sheet are lost to a stale echo
- **Date:** 2026-12-01
- **Area:** Chat folders sheet
- **Symptoms:** Two quick edits (A, then B) could end with the sheet showing A.
- **Root cause:** The echo guard compared each host emission only with the last committed value. When
  the host's echo of A arrived after B was committed, the sheet adopted A.
- **Failed attempts:** None.
- **Working fix:** `FlashChatFolderDraftSync` keeps a bounded queue of pending commits, normalised
  through the codec.
  - An echo retires the queue up to and including that echo.
  - A foreign value is adopted only when nothing is in flight.
  - An oversized document is refused and the sheet reverts to the host's value.
- **Verification:** `FlashChatFolderFixesTest` (6 tests) passed. Device check TGFIX-CHAT-02 is owed.
- **Related files:**
  - `ui/chat/.../FlashChatFolder.kt`
  - `ui/chat/.../FlashChatFoldersSheet.kt`
- **Status:** OPEN until TGFIX-CHAT-02 passes.

### ERROR-1089 — Album merged reaction chip miscounts and only partly toggles
- **Date:** 2026-12-01
- **Area:** Album rows (ADR-378)
- **Symptoms:**
  - The same person reacting with one emoji to two photos showed "2".
  - Tapping your own merged reaction removed it from only the first photo, so the chip still showed it.
- **Root cause:** The merge summed `count` but unioned `reactorIds`. `reactionOwner` picked the first
  member carrying the emoji.
- **Failed attempts:** None.
- **Working fix:** `FlashAlbumReactionMath`:
  - `merge` counts the union of reactors when the ids are complete. Otherwise it takes the sum minus your
    repeated reactions.
  - `toggleTargets` toggles every member carrying your reaction. Otherwise it adds the reaction to the
    newest photo only.
  - `detailsOwner` opens the details on the member with the most reactors.
- **Verification:** NOT RUN (Gradle stopped by the owner). The tests are in `FlashAlbumFixesTest`.
  TGFIX-CHAT-03 is owed.
- **Related files:**
  - `ui/chat/.../FlashAlbumMath.kt`
  - `ui/chat/.../FlashMessageAlbum.kt`
- **Status:** OPEN

### ERROR-1090 — Desktop right-click on an album tile targets the newest photo
- **Date:** 2026-12-01
- **Area:** Album rows / desktop pointer input
- **Symptoms:** Right-clicking any tile in an album opened actions for the newest photo.
- **Root cause:** `FlashImageTile` left secondary presses unconsumed. The album surface's handler then
  always called `onLongPress(representative)` and did not check whether the press was consumed. Related
  problem: `FlashImageGrid` forwarded `onTileBounds` only to the single-tile layout.
- **Failed attempts:** None.
- **Working fix:**
  - `FlashImageGrid` gained `onImageSecondaryClick(index)`. The tile consumes the press and invokes it,
    and the "+N" overlay forwards right-clicks for tile 3.
  - The album passes the callback on desktop. The album's own handler skips consumed events.
  - Every grid shape now reports tile bounds.
- **Verification:** NOT RUN. TGFIX-CHAT-04 is owed (desktop).
- **Related files:**
  - `ui/chat/.../FlashImageGrid.kt`
  - `ui/chat/.../FlashMessageAlbum.kt`
- **Status:** OPEN

### ERROR-1091 — Album row key changes on head deletion or older-page prepend
- **Date:** 2026-12-01
- **Area:** Message list / album rows / DT-05 anchors
- **Symptoms:** Two cases changed the lazy key:
  - deleting an album's first photo;
  - loading an older page whose photo joined the album.

  The row then lost its state, could replay the entrance, and an anchor saved on the old key missed.
- **Root cause:** `buildRows` keyed a row by its first member's id. The entrance was gated on "key not
  seen" rather than "newly arrived".
- **Failed attempts:** None.
- **Working fix:**
  - `FlashAlbumRowKeyer`, one per conversation, reuses a member's previous key when that key is the
    row's own member or a deleted id. Keys stay unique.
  - `rowIndexForMessage` also matches the retained key.
  - `FlashAlbumMath.isNewArrival` gates the entrance.
- **Verification:** NOT RUN. The tests are in `FlashAlbumFixesTest` (5 tests). TGFIX-CHAT-05 is owed.
- **Related files:**
  - `ui/chat/.../FlashAlbumMath.kt`
  - `ui/chat/.../FlashMessageList.kt`
- **Status:** OPEN

## ADR amendment texts (for `docs/decisions.md`)

**ADR-376 amendment (2026-12-01, TGFIX-CHAT).**
- A host that loads folders asynchronously must pass `foldersLoaded`. The list must not reset a custom
  selection while loading.
- The folders sheet edits through `FlashChatFolderDraftSync`, a pending-commit queue, so host echoes
  never rewind newer edits.
- An oversized document is refused, the draft reverts, and the sheet says so.
- Folder names are unique, case-insensitively, including the built-in names.
- Deleting chats prunes them from every folder.
- Search inside a folder is scoped until the user taps "Search all".
- The folder pager swipe is deferred: it conflicts with swipe-to-archive on Android rows. Owner decision.

**ADR-378 amendment (2026-12-01, TGFIX-CHAT).**
- Album keys are stable: `FlashAlbumRowKeyer` keeps a retained message id as the key. The key is not
  always the first member.
- Pending photos fold, and the album shows the least-advanced delivery status. Failed photos still split.
- A merged reaction counts people. A tap edits every member carrying your reaction, or adds it to the
  newest photo.
- Tile-level actions target the tile: tap, long-press and desktop right-click.
- Albums support swipe-to-reply, which replies to the newest photo.

**ADR-379 amendment (2026-12-01, TGFIX-CHAT).**
- Geometry lives in the per-conversation, bounded `FlashChatGeometry`, keyed by `(message id, tile
  index)` and by image id, with a member-to-row index. Rows are forgotten on dispose.
- Overlays read animation state only in layout and draw lambdas.
- Reaction flights land on the member's tile and drop when their target row scrolls out.
- The row entrance is a spring, played only for genuinely new rows.
- The conversation list draws behind the header and composer (`chromePadding`).

## Device tests (for `docs/testing/TEST-BACKLOG.md`)

### TGFIX-CHAT-01 — Folder selection survives recreation (Android)
- **Setup:** Android phone with two custom folders.
- **Steps:** Select folder "Work". Rotate the phone. Then use "Don't keep activities" and return to the
  app.
- **Pass:** "Work" stays selected and its chats are listed. There is no flash of "All".
- **Source:** ERROR-1087. **Status:** TODO

### TGFIX-CHAT-02 — Rapid folder edits are kept
- **Steps:** In the folders sheet, quickly rename a folder, toggle "show in tab bar", and add a chat,
  all within about 1 s.
- **Pass:** All three changes are shown and persist after closing and reopening the sheet.
- **Also:** Adding so many chats that the document exceeds 64 KiB shows "Too many chats in folders to
  save", and the sheet shows the saved state.
- **Source:** ERROR-1088. **Status:** TODO

### TGFIX-CHAT-03 — Album reaction chip
- **Setup:** A 3-photo album.
- **Steps:**
  1. React 👍 to photos 1 and 3 from one device. A second device reacts 👍 to photo 2.
  2. Tap the merged 👍 on the first device.
- **Pass:**
  - After step 1, the chip reads 2.
  - After step 2, your 👍 is removed from photos 1 and 3, and the chip reads 1 and is not highlighted.
- **Source:** ERROR-1089. **Status:** TODO

### TGFIX-CHAT-04 — Right-click an album tile (Windows desktop)
- **Steps:** Right-click tile 2 of a 3-photo album, then tile 4 of a 5+ album (the "+N" overlay), then
  the bubble edge below the mosaic.
- **Pass:**
  - Tile 2 opens actions for photo 2.
  - The overlay opens actions for photo 4.
  - The bubble edge opens actions for the newest photo.
- **Source:** ERROR-1090. **Status:** TODO

### TGFIX-CHAT-05 — Album key stability
- **Steps:**
  1. Delete the first photo of a visible 3-photo album.
  2. In a long chat whose oldest loaded message is an album head, scroll up so an older page loads a
     photo that joins it.
- **Pass:** No entrance animation replays. The scroll position does not jump. The album stays in place.
- **Source:** ERROR-1091. **Status:** TODO

### TGFIX-CHAT-06 — Viewer opens from the tapped tile (multi-photo message)
- **Steps:** Tap tile 3 of a multi-photo message, close the viewer, then tap tile 1.
- **Pass:** Each hero opens from the tile that was tapped, not from the last tile.
- **Source:** finding 5. **Status:** TODO

### TGFIX-CHAT-07 — Pending batch folds
- **Steps:** Send 3 photos at once to a peer that is online but slow.
- **Pass:**
  - Once the photos render, they form one album.
  - The album shows the clock until every photo is delivered.
  - A failed photo appears as its own retryable bubble.
- **Note:** Per-tile upload progress is not built.
- **Source:** finding 7. **Status:** TODO

### TGFIX-CHAT-08 — Overlays do not recompose per frame
- **Steps:** With a Compose recomposition counter or Layout Inspector, send a text (morph) and react from
  the context menu (flight).
- **Pass:** `FlashMessageList` does not recompose on every frame during either animation. Recompositions
  happen only at start and end.
- **Source:** finding 8. **Status:** TODO

### TGFIX-CHAT-09 — Reaction flight target
- **Steps:**
  1. React to photo 2 of an album.
  2. Then react to a message and immediately fling it off screen.
  3. Switch chats mid-flight.
- **Pass:**
  - In step 1, the glyph lands on photo 2.
  - In step 2, the flight disappears when the row leaves.
  - In step 3, no glyph appears in the other chat.
- **Source:** finding 9. **Status:** TODO

### TGFIX-CHAT-10 — Search scoped to a folder
- **Steps:** Select "Work" and search for a name that exists only outside "Work".
- **Pass:** "Searching in Work · Search all" is shown. Tapping "Search all" finds the chat. Clearing the
  search returns to the scoped state.
- **Source:** finding 10. **Status:** TODO

### TGFIX-CHAT-11 — Folder motion
- **Steps:** Tap tabs left and right. Receive messages in a chat in a background folder.
- **Pass:**
  - The indicator stretches toward the new tab and settles.
  - Rows slide in from the side of the new tab.
  - The badge count rolls.
  - With reduce motion on, everything snaps.
- **Source:** polish. **Status:** TODO

### TGFIX-CHAT-12 — Tile cross-fade
- **Steps:** Open a chat with uncached photos. Scroll away and back.
- **Pass:** First decodes fade in over the placeholder in about 160 ms. Cached tiles on scroll-back
  appear without a fade. With reduce motion or the ultra-low tier there is no fade.
- **Source:** polish. **Status:** TODO

### TGFIX-CHAT-13 — List behind the chrome
- **Steps:** Scroll a chat with the keyboard closed, then open the keyboard, and receive a message while
  at the bottom.
- **Pass:**
  - Rows pass under the header and composer.
  - The newest row rests just above the composer.
  - The new-messages pill sits above the composer.
  - Opening the keyboard keeps the newest row visible.
  - The pinned banner and jump-to-message still work.
- **Source:** layout change. **Status:** TODO

### TGFIX-CHAT-14 — Spring entrance only for new rows
- **Steps:**
  1. Open a chat.
  2. Scroll up to page in history.
  3. Receive a message, then send one.
- **Pass:**
  - Steps 1 and 2 play no entrance.
  - In step 3, each new row springs in once.
  - Deleting a message collapses the gap smoothly.
- **Source:** polish. **Status:** TODO

### TGFIX-CHAT-15 — Owed host gate
- **Steps:** Run `tools\flash-gradle.cmd :ui:chat:jvmTest :ui:chat:testAndroidHostTest :app:compileDebugKotlin :desktop:compileKotlinJvm :app:lintDebug`.
- **Pass:** All tasks succeed, 0 failures.
- **Source:** commits `1d1eae8d`, `3c095dd7`, which were never compiled. **Status:** TODO
