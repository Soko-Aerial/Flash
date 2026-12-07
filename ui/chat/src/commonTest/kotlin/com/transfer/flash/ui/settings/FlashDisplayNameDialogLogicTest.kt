package com.transfer.flash.ui.settings

import com.transfer.flash.ui.chat.FlashOrgStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Common-test verification for [FlashDisplayNameMath] validation and admin-lock handling. */
class FlashDisplayNameDialogLogicTest {

    @Test
    fun `default cleaner trims valid names and rejects empty or whitespace-only drafts`() {
        val valid = FlashDisplayNameMath.validate("  Aurora  ")
        assertTrue(valid.canSave)
        assertEquals("Aurora", valid.cleanedName)
        assertNull(valid.errorText)
        assertNull(valid.statusText)

        for (blank in listOf("", " ", "   \t\n  ")) {
            val rejected = FlashDisplayNameMath.validate(blank)
            assertFalse(rejected.canSave, "blank '$blank' must disable Save")
            assertNull(rejected.cleanedName)
            assertEquals(FlashOrgStrings.DEVICE_NAME_INVALID, rejected.errorText)
            assertNull(rejected.statusText)
        }
    }

    @Test
    fun `custom cleanName returning null rejects control-only input and passes cleaned output on save`() {
        val stripControls: (String) -> String? = { raw ->
            raw.filter { ch -> ch >= ' ' && ch != '\u007F' && ch != '\u200B' && ch != '\u202E' }
                .trim()
                .ifEmpty { null }
        }

        val controlOnly = FlashDisplayNameMath.validate(
            draft = "\u0000\u200B\u202E\u007F  ",
            cleanName = stripControls,
        )
        assertFalse(controlOnly.canSave)
        assertNull(controlOnly.cleanedName)
        assertEquals(FlashOrgStrings.DEVICE_NAME_INVALID, controlOnly.errorText)

        val cleaned = FlashDisplayNameMath.validate(
            draft = "  \u200BAurora\u0007  ",
            cleanName = stripControls,
        )
        assertTrue(cleaned.canSave)
        assertEquals("Aurora", cleaned.cleanedName)
        assertNull(cleaned.errorText)
    }

    @Test
    fun `admin lock blocks local save and surfaces organisation lock notice`() {
        val locked = FlashDisplayNameMath.validate(
            draft = "My Custom Name",
            isAdminLocked = true,
        )
        assertFalse(locked.canSave)
        assertNull(locked.cleanedName)
        assertNull(locked.errorText)
        assertEquals(FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED, locked.statusText)
    }
}
