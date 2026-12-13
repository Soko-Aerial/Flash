package com.transfer.flash.ui.chat

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlashPopupMenuWiringTest {
    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "ui/chat/src/commonMain").isDirectory && File(dir, "docs/ui/parity/overflow-menu/geometry.md").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate Flash repository root from ${System.getProperty("user.dir")}")
    }

    /**
     * Strips `//` line comments and `/* ... */` block comments outside quoted string literals so
     * wiring checks inspect real code/strings without failing on doc comments referencing old types.
     */
    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var inString = false
        var inChar = false
        var escape = false
        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            if (inString) {
                out.append(c)
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (inChar) {
                out.append(c)
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == '\'') {
                    inChar = false
                }
                i++
                continue
            }
            if (c == '/' && next == '/') {
                while (i < source.length && source[i] != '\n') i++
                continue
            }
            if (c == '/' && next == '*') {
                i += 2
                while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(source.length)
                continue
            }
            if (c == '"') inString = true else if (c == '\'') inChar = true
            out.append(c)
            i++
        }
        return out.toString()
    }

    @Test
    fun flashConversationMenuHasZeroMaterial3DropdownOrFixed252Dp() {
        val root = findRepoRoot()
        val file = File(root, "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashConversationMenu.kt")
        val code = stripKotlinComments(file.readText())

        assertFalse(code.contains("DropdownMenu"), "M1 must not reference Material3 DropdownMenu")
        assertFalse(code.contains("DropdownMenuItem"), "M1 must not reference Material3 DropdownMenuItem")
        assertFalse(code.contains("HorizontalDivider"), "M1 must not reference Material3 HorizontalDivider")
        assertFalse(code.contains("252.dp"), "M1 must not lock menu width to legacy 252.dp")
        assertTrue(code.contains("FlashPopupMenu("), "FlashConversationMenu must delegate to FlashPopupMenu")
        assertTrue(code.contains("FlashHaptic.Tick"), "FlashConversationMenu must preserve FlashHaptic.Tick")
    }

    @Test
    fun conversationHeaderProvidesItsMoreButtonForPopupFocusReturn() {
        val chat = File(findRepoRoot(), "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat")
        val header = stripKotlinComments(File(chat, "FlashChatHeader.kt").readText())
        val popup = stripKotlinComments(File(chat, "FlashPopupMenu.kt").readText())

        assertTrue(header.contains(".focusRequester(menuAnchorFocusRequester)"))
        assertTrue(header.contains("LocalFlashPopupAnchorFocusRequester provides menuAnchorFocusRequester"))
        assertTrue(popup.contains("LocalFlashPopupAnchorFocusRequester.current"))
        assertTrue(popup.contains("FlashPopupMenuMath.place("))
        assertTrue(popup.contains("layoutDirection = layoutDirection"))
    }

    @Test
    fun flashPopupMenuDrivesSingleAnimatableInGraphicsAndDrawPhases() {
        val root = findRepoRoot()
        val file = File(root, "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashPopupMenu.kt")
        val code = stripKotlinComments(file.readText())

        assertTrue(code.contains("FlashPopupMenuMath.fillContainer("), "Container must use FlashPopupMenuMath.fillContainer")
        assertTrue(code.contains("FlashPopupMenuMath.fillItem("), "Items must use FlashPopupMenuMath.fillItem")
        assertTrue(code.contains(".graphicsLayer {"), "Motion must apply via graphicsLayer")
        assertTrue(code.contains(".drawWithContent {"), "Reveal clip must apply inside drawWithContent")
        assertFalse(code.contains("SubcomposeLayout"), "FlashPopupMenu must not use per-frame SubcomposeLayout")
    }

    private fun checkOwnedMenu(path: String, vararg expectedInOrder: String) {
        val file = File(findRepoRoot(), "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/$path.kt")
        val code = stripKotlinComments(file.readText())
        assertFalse("DropdownMenu" in code, "$path must not import or call Material menus")
        assertTrue(".focusRequester(menu.anchor)" in code, "$path must attach the focus requester")
        var index = code.indexOf("FlashPopupMenu(")
        assertTrue(index >= 0, "$path must use the shared popup")
        for (token in expectedInOrder) {
            index = code.indexOf(token, startIndex = index)
            assertTrue(index >= 0, "$path missing or reordered: $token")
            index += token.length
        }
    }

    @Test
    fun ownedActionsKeepTickDismissThenDispatchAndSharedPlacement() {
        val source = File(findRepoRoot(), "ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashPopupMenu.kt")
        val code = stripKotlinComments(source.readText())
        assertTrue("anchorFocusRequester = state.anchor" in code)
        assertTrue("rowStartInsetPx = rowStartInsetPx" in code)
        assertTrue("haptics(FlashHaptic.Tick)" in code)
        val click = code.substringAfter("haptics(FlashHaptic.Tick)")
        assertTrue("item.onClick()" in click && "state.dismiss()" in click.substringBefore("item.onClick()"))
    }

    @Test
    fun newChatMenuPreservesDestinations() = checkOwnedMenu(
        "chat/FlashChatListTopBar", "effectiveNewChatClick", "onNewGroupClick",
        "onJoinWithLinkClick", "onBrowseOrgGroupsClick",
    )

    @Test
    fun selectionMenuUsesCurrentArchiveDirection() = checkOwnedMenu(
        "chat/FlashChatListSelectionBar", "onMarkRead", "if (isArchivedView) onUnarchive else onArchive",
    )

    @Test
    fun memberMenuKeepsRoleActionsAndDestructiveRemoval() = checkOwnedMenu(
        "chat/FlashGroupMembersSheet", "onVerify", "onPromote", "onDemote", "destructive = true", "onRemove",
    )

    @Test
    fun pairedPeerMenuKeepsClipboardVerificationHintAndUnpair() = checkOwnedMenu(
        "nearby/FlashNearbyScreen", "onInspect", "clipboard.setText(AnnotatedString(trusted.id))",
        "Confirm 6-digit code again", "onVerify", "destructive = true", "onRevoke",
    )

    @Test
    fun rowContextMenuKeepsStartInsetAndUnreadGuard() = checkOwnedMenu(
        "chat/FlashChatListRow", "rowStartInset = FlashSpacing.space16", "onPinToggle", "onMuteToggle",
        "item.unreadCount > 0", "onMarkRead", "onArchive(item.id)", "onLongClick", "destructive = true", "onDelete",
    )

    @Test
    fun tokensMatchGeometryDocOneToOne() {
        val root = findRepoRoot()
        val tokensFile = File(root, "ui/theme/src/commonMain/kotlin/com/transfer/flash/ui/theme/FlashPopupMenuTokens.kt")
        val geometryDoc = File(root, "docs/ui/parity/overflow-menu/geometry.md").readText()
        val tokensSource = tokensFile.readText()

        val rowRegex = Regex("""^\|\s*`([A-Za-z0-9_]+)`\s*\|\s*`([^`]+)`\s*\|""", RegexOption.MULTILINE)
        val docEntries = rowRegex.findAll(geometryDoc)
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { (name, _) -> name != "openCurve" }
            .toList()

        assertTrue(docEntries.size >= 20, "Expected >= 20 documented tokens in geometry.md, found ${docEntries.size}")
        for ((name, valueLiteral) in docEntries) {
            assertTrue(
                tokensSource.contains(name),
                "FlashPopupMenuTokens is missing documented token '$name'",
            )
            assertTrue(
                tokensSource.contains("Parity:"),
                "FlashPopupMenuTokens must retain Parity KDoc references",
            )
            assertTrue(
                tokensSource.contains(valueLiteral),
                "FlashPopupMenuTokens does not contain '$valueLiteral' documented for '$name'",
            )
        }
    }
}
