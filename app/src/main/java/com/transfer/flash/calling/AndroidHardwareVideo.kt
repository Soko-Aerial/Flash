package com.transfer.flash.calling

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/**
 * J-07 (review 2026-12-17): whether this phone has a hardware H.264 encoder and decoder, so `hwv1` is advertised only when
 * it is true. Claiming it everywhere made every peer prefer H.264 with a phone that then encoded it in software, the
 * costliest choice on exactly the devices least able to afford it. The desktop already probes (ADR-404).
 *
 * Read once per process: the codec list does not change while the app runs.
 */
internal object AndroidHardwareVideo {
    val supportsHardwareH264: Boolean by lazy {
        runCatching {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            val h264 = codecs.filter { info -> info.supportedTypes.any { it.equals(H264, ignoreCase = true) } }
            h264.any { it.isEncoder && isHardware(it) } && h264.any { !it.isEncoder && isHardware(it) }
        }.getOrDefault(false)
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isAlias
        } else {
            isHardwareName(info.name)
        }

    /** Before API 29 the platform does not say; the software codecs have well-known name prefixes. */
    internal fun isHardwareName(name: String): Boolean {
        val lower = name.lowercase()
        return SOFTWARE_PREFIXES.none { lower.startsWith(it) }
    }

    private const val H264 = "video/avc"
    private val SOFTWARE_PREFIXES = listOf("omx.google.", "c2.android.", "omx.ffmpeg.", "c2.google.")
}
