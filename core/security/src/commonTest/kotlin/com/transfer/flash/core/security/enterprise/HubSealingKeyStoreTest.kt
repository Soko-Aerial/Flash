@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.security.enterprise

import com.transfer.flash.core.security.crypto.SoftwareFlashCrypto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-126: the byte form of the stored sealing key, the fingerprint, and the key-change pin rules. */
class HubSealingKeyStoreTest {

    @Test
    fun theCodecRoundTripsAKeyThatStillSealsAndOpens() {
        val key = HubSealingKeyPair.generate()
        val restored = assertNotNull(HubSealingKeyCodec.decode(HubSealingKeyCodec.encode(key)))
        assertContentEquals(key.publicKeyEncoded, restored.publicKeyEncoded)
        // The restored private half really is the same key: something sealed to the public key opens with it.
        val sender = SoftwareFlashCrypto()
        val payload = assertNotNull(HubSealing.seal(sender, "a", "b", key.publicKeyEncoded, "m", 1L, "T", "body"))
        val opened = assertNotNull(HubSealing.open(restored, sender.identityPublicKeyEncoded, "a", "b", "m", 1L, payload))
        assertEquals("body", opened.body)
    }

    @Test
    fun theCodecRejectsEverythingThatIsNotItsOwnOutput() {
        val good = HubSealingKeyCodec.encode(HubSealingKeyPair.generate())
        assertNull(HubSealingKeyCodec.decode(ByteArray(0)))
        assertNull(HubSealingKeyCodec.decode(byteArrayOf(1, 0, 0)))
        assertNull(HubSealingKeyCodec.decode(good.copyOf().also { it[0] = 2 }), "an unknown version is not guessed at")
        assertNull(HubSealingKeyCodec.decode(good.copyOf(40)), "a truncated key is not returned")
        assertNull(HubSealingKeyCodec.decode(ByteArray(120) { it.toByte() }))
    }

    @Test
    fun theMemoryStoreKeepsOneKeyAndClearRemovesIt() = runTest {
        val store = MemoryHubSealingKeyStore()
        assertNull(store.load())
        val key = HubSealingKeyPair.generate()
        store.save(key)
        assertContentEquals(key.publicKeyEncoded, store.load()!!.publicKeyEncoded)
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun theFingerprintIsStableAndDiffersPerKey() {
        val a = HubSealingKeyPair.generate().publicKeyEncoded
        val b = HubSealingKeyPair.generate().publicKeyEncoded
        assertEquals(HubSealingFingerprint.of(a), HubSealingFingerprint.of(a))
        assertNotEquals(HubSealingFingerprint.of(a), HubSealingFingerprint.of(b))
        assertEquals(64, HubSealingFingerprint.of(a).length)
        assertEquals(4 * 4 + 3, HubSealingFingerprint.short(HubSealingFingerprint.of(a)).length)
    }

    // ----- pin rules -----

    @Test
    fun theFirstKeyIsRememberedAndTheSameKeyIsTheSame() {
        val first = HubSealingPinMath.evaluate(null, "aaa")
        assertEquals(HubKeyVerdict.FIRST_USE, first.verdict)
        assertEquals(HubSealingPin("aaa"), first.next)
        assertEquals(HubKeyVerdict.SAME, HubSealingPinMath.evaluate(first.next, "aaa").verdict)
    }

    @Test
    fun aDifferentKeyBlocksAndKeepsTheOldPinUntilConfirmed() {
        val changed = HubSealingPinMath.evaluate(HubSealingPin("aaa"), "bbb")
        assertEquals(HubKeyVerdict.CHANGED, changed.verdict)
        assertEquals("aaa", changed.next.pinned, "the remembered key is not replaced by the unconfirmed one")
        assertEquals("bbb", changed.next.pending)
        assertTrue(changed.next.blocked)
        assertEquals(HubSealingPin("bbb"), HubSealingPinMath.confirm(changed.next))
    }

    @Test
    fun theDirectoryGoingBackToThePinnedKeyClearsTheBlock() {
        val blocked = HubSealingPin("aaa", pending = "bbb")
        val back = HubSealingPinMath.evaluate(blocked, "aaa")
        assertEquals(HubKeyVerdict.SAME, back.verdict)
        assertFalse(back.next.blocked)
    }

    @Test
    fun theCodecOfPinsRoundTripsAndSkipsBrokenLines() {
        val pins = mapOf("dev-1" to HubSealingPin("aa"), "dev-2" to HubSealingPin("bb", "cc"))
        assertEquals(pins, HubSealingPinCodec.decode(HubSealingPinCodec.encode(pins)))
        assertEquals(mapOf("ok" to HubSealingPin("x")), HubSealingPinCodec.decode("garbage\n\nok\tx\n\ty"))
        assertTrue(HubSealingPinCodec.decode(null).isEmpty())
    }

    @Test
    fun pinsPersistAndABlockedPeerStaysBlockedAfterARestart() = runTest {
        val store = MemoryHubSealingPinStore()
        val pins = HubSealingPins(store)
        assertEquals(HubKeyVerdict.FIRST_USE, pins.check("bob", "k1"))
        assertEquals(HubKeyVerdict.CHANGED, pins.check("bob", "k2"))
        assertTrue(pins.blocked.value.containsKey("bob"))

        val afterRestart = HubSealingPins(store)
        afterRestart.load()
        assertTrue(afterRestart.isBlocked("bob"), "a changed key must not be forgotten by a restart")
        assertTrue(afterRestart.blocked.value.containsKey("bob"))

        assertEquals(HubKeyVerdict.CHANGED, afterRestart.check("bob", "k3"))
        assertFalse(afterRestart.confirm("bob", "k2"), "the previous prompt must not approve the replacement")
        assertEquals("k3", afterRestart.blocked.value.getValue("bob").pending)
        assertTrue(afterRestart.confirm("bob", "k3"))
        assertFalse(afterRestart.isBlocked("bob"))
        assertEquals(HubKeyVerdict.SAME, afterRestart.check("bob", "k3"))
        assertFalse(afterRestart.confirm("bob", "k3"), "nothing is waiting any more")
        assertTrue(afterRestart.blocked.value.isEmpty())
    }

    @Test
    fun aFailedPinWriteStillProtectsThisRun() = runTest {
        val store = MemoryHubSealingPinStore().also { it.failSaves = true }
        val pins = HubSealingPins(store)
        pins.check("bob", "k1")
        assertEquals(HubKeyVerdict.CHANGED, pins.check("bob", "k2"))
        assertTrue(pins.isBlocked("bob"))
    }

    @Test
    fun rotateAtomicallyReplacesPinnedKeyClearsPendingAndRejectsStaleCallers() = runTest {
        val store = MemoryHubSealingPinStore()
        val pins = HubSealingPins(store)
        assertFalse(pins.rotate("bob", "k1", "k2"), "rotation requires an existing pin")
        assertEquals(HubKeyVerdict.FIRST_USE, pins.check("bob", "k1"))
        assertEquals(HubKeyVerdict.CHANGED, pins.check("bob", "k-old-pending"))
        assertTrue(pins.isBlocked("bob"))

        // Stale expectedOld does not rotate.
        assertFalse(pins.rotate("bob", "wrong", "k2"))
        assertTrue(pins.isBlocked("bob"))

        // Matching expectedOld rotates k1 -> k2, clears pending block, and returns true once.
        assertTrue(pins.rotate("bob", "k1", "k2"))
        assertFalse(pins.rotate("bob", "k1", "k2"), "second concurrent caller sees false")
        assertFalse(pins.rotate("bob", "k2", "k2"), "no-op same fingerprint returns false")
        assertFalse(pins.isBlocked("bob"))
        assertEquals(HubSealingPin(pinned = "k2", pending = null), pins.pinOf("bob"))

        // Second rotation k2 -> k3 in a row succeeds and persists across reload.
        assertTrue(pins.rotate("bob", "k2", "k3"))
        val reloaded = HubSealingPins(store)
        reloaded.load()
        assertEquals(HubSealingPin(pinned = "k3", pending = null), reloaded.pinOf("bob"))
        assertFalse(reloaded.isBlocked("bob"))
    }

    /** ERROR-1105: the identity a pinned key was bound to is stored with the pin and survives a restart. */
    @Test
    fun theRecordedIdentitySurvivesARestartAndMovesOnlyByRotateOrConfirm() = runTest {
        val store = MemoryHubSealingPinStore()
        val pins = HubSealingPins(store)
        pins.bindIdentity("bob", "ID1") // no pin yet: nothing to bind to
        assertNull(pins.pinOf("bob"))

        assertEquals(HubKeyVerdict.FIRST_USE, pins.check("bob", "k1"))
        pins.bindIdentity("bob", "ID1")
        pins.bindIdentity("bob", "ID2") // a recorded identity is never overwritten by a bind
        assertEquals(HubSealingPin(pinned = "k1", identity = "ID1"), pins.pinOf("bob"))
        assertEquals(HubKeyVerdict.SAME, pins.check("bob", "k1"))
        assertEquals("ID1", pins.pinOf("bob")?.identity, "a SAME check keeps the identity")

        val restarted = HubSealingPins(store)
        assertEquals(HubSealingPin(pinned = "k1", identity = "ID1"), restarted.pinOf("bob"))

        // A change keeps the old identity while it waits; confirming drops it so the next check records it again.
        assertEquals(HubKeyVerdict.CHANGED, restarted.check("bob", "k2"))
        assertEquals(HubSealingPin(pinned = "k1", pending = "k2", identity = "ID1"), restarted.pinOf("bob"))
        restarted.bindIdentity("bob", "ID9")
        assertEquals("ID1", restarted.pinOf("bob")?.identity, "no bind while a change is pending")
        assertTrue(restarted.confirm("bob", "k2"))
        assertEquals(HubSealingPin(pinned = "k2"), restarted.pinOf("bob"))

        // rotate carries the new identity; SCH-06: without one it records none rather than the old key's.
        restarted.bindIdentity("bob", "ID2")
        assertTrue(restarted.rotate("bob", "k2", "k3"))
        assertEquals(HubSealingPin(pinned = "k3"), restarted.pinOf("bob"))
        assertTrue(restarted.rotate("bob", "k3", "k4", newIdentity = "ID3"))
        assertEquals(HubSealingPin(pinned = "k4", identity = "ID3"), HubSealingPins(store).pinOf("bob"))
    }

    @Test
    fun theCodecOfPinsCarriesTheIdentityAndStillReadsOldLines() {
        val pins = mapOf(
            "a" to HubSealingPin("p1"),
            "b" to HubSealingPin("p2", pending = "q2"),
            "c" to HubSealingPin("p3", identity = "ID3"),
            "d" to HubSealingPin("p4", pending = "q4", identity = "ID4"),
        )
        assertEquals(pins, HubSealingPinCodec.decode(HubSealingPinCodec.encode(pins)))
        // Lines written before ERROR-1105 have two or three fields and decode with no identity.
        val old = HubSealingPinCodec.decode("x\tp1\ny\tp2\tq2")
        assertEquals(mapOf("x" to HubSealingPin("p1"), "y" to HubSealingPin("p2", pending = "q2")), old)
        // More than four fields is not a line this build wrote.
        assertTrue(HubSealingPinCodec.decode("z\tp\tq\tid\textra").isEmpty())
    }

    // SCH-02: a damaged store is not a smaller one.
    @Test
    fun theStrictPinDecoderRejectsDamageButReadsEveryValidForm() {
        assertEquals(emptyMap(), HubSealingPinCodec.decodeOrNull(null))
        assertEquals(emptyMap(), HubSealingPinCodec.decodeOrNull("  \n"))
        assertNull(HubSealingPinCodec.decodeOrNull("ok\tx\ngarbage"))
        assertNull(HubSealingPinCodec.decodeOrNull("\tx"))
        assertEquals(
            mapOf("x" to HubSealingPin("p1"), "z" to HubSealingPin("p", pending = "q", identity = "id")),
            HubSealingPinCodec.decodeOrNull("x\tp1\n\nz\tp\tq\tid\tfrom-a-newer-build"),
        )
    }

    private class FlakyPinStore(var stored: Map<String, HubSealingPin>) : HubSealingPinStore {
        var unreadable = true
        override suspend fun load(): Map<String, HubSealingPin> {
            if (unreadable) throw HubSealingPinsUnavailableException("disk busy")
            return stored
        }
        override suspend fun save(pins: Map<String, HubSealingPin>) {
            stored = pins
        }
    }

    @Test
    fun anUnreadablePinStoreNeverTurnsAKnownColleagueIntoAFirstUse() = runTest {
        val store = FlakyPinStore(mapOf("bob" to HubSealingPin("old-key")))
        val pins = HubSealingPins(store)
        val refused = runCatching { pins.check("bob", "hub-served-key") }.exceptionOrNull()
        assertTrue(refused is HubSealingPinsUnavailableException, "no verdict while the pins cannot be read")
        assertEquals(mapOf("bob" to HubSealingPin("old-key")), store.stored, "nothing was written over the real pins")

        store.unreadable = false
        assertEquals(HubKeyVerdict.CHANGED, pins.check("bob", "hub-served-key"), "the retry reads the real pin")
        assertTrue(pins.isBlocked("bob"))
    }

    @Test
    fun anOtherwiseFailingStoreIsReportedAsUnavailable() = runTest {
        val pins = HubSealingPins(object : HubSealingPinStore {
            override suspend fun load(): Map<String, HubSealingPin> = error("boom")
            override suspend fun save(pins: Map<String, HubSealingPin>) = Unit
        })
        assertTrue(runCatching { pins.load() }.exceptionOrNull() is HubSealingPinsUnavailableException)
    }
}
