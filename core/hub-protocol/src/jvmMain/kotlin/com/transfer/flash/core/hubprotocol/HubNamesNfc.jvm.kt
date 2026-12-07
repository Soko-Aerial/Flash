package com.transfer.flash.core.hubprotocol

import java.text.Normalizer

internal actual fun normalizeNfc(input: String): String =
    if (Normalizer.isNormalized(input, Normalizer.Form.NFC)) {
        input
    } else {
        Normalizer.normalize(input, Normalizer.Form.NFC)
    }
