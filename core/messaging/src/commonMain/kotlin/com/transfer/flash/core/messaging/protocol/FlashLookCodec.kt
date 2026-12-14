package com.transfer.flash.core.messaging.protocol

/** ADR-405. The entire grammar is ASCII, so the character bound also bounds accepted wire bytes. */
public object FlashLookCodec {
    /** Exact direct-family discriminator. */
    public const val PREFIX: String = "FLASH_LOOK"
    /** HELLO capability. */
    public const val FEATURE: String = "lk1"
    /** Local ID space reserved for typed outbox rows. */
    public const val ID_PREFIX: String = "lk1-"
    private val id = Regex("lk1-[0-9a-f]{48}")
    private val preset = Regex("[a-z0-9]{1,24}")
    private val rgb = Regex("[A-F0-9]{6}")

    /** Validate local input too. In particular, no photo descriptor can be encoded. */
    public fun encode(frame: MessageWireFrame.Look): String? {
        if (!id.matches(frame.id) || !preset.matches(frame.preset)) return null
        if ((frame.preset == "custom") != (frame.custom != null)) return null
        if (frame.custom != null && !rgb.matches(frame.custom)) return null
        if (frame.accent != null && !rgb.matches(frame.accent)) return null
        return "$PREFIX 1|${frame.id}|${frame.preset}|${frame.custom ?: "-"}|${frame.accent ?: "-"}"
    }

    /** Strict canonical decode. Check length before splitting, and never accept extra fields. */
    public fun decode(raw: String): MessageWireFrame.Look? {
        if (raw.length > 128 || !raw.startsWith("$PREFIX 1|")) return null
        val f = raw.split('|', limit = 6)
        if (f.size != 5) return null
        val frame = MessageWireFrame.Look(f[1], f[2], f[3].takeUnless { it == "-" }, f[4].takeUnless { it == "-" })
        return frame.takeIf { encode(it) == raw }
    }
}

/** Preserve request order before asynchronous queue writes, even across equal or regressing clocks. */
internal class LookOrder {
    private val last = kotlinx.coroutines.flow.MutableStateFlow(0L)

    fun next(now: Long): String {
        while (true) {
            val previous = last.value
            val next = maxOf(now, previous + 1)
            if (last.compareAndSet(previous, next)) return next.toString(16).padStart(16, '0')
        }
    }
}
