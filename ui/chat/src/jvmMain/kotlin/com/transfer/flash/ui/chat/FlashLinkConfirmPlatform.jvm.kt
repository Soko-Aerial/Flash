package com.transfer.flash.ui.chat

import java.net.IDN

internal actual fun toAsciiHost(host: String): String = try {
    IDN.toASCII(host, IDN.ALLOW_UNASSIGNED)
} catch (_: Exception) {
    host
}
