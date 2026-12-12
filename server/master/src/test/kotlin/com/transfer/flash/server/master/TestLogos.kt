package com.transfer.flash.server.master

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO

/** A small real PNG in one [rgb] colour, as the hub's normaliser would hand it over, and its 64 lower-hex SHA-256. */
internal class TestLogo(rgb: Int = 0x2E7D6B) {
    val png: ByteArray = ByteArrayOutputStream().also { out ->
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until 16) for (y in 0 until 16) image.setRGB(x, y, (0xFF shl 24) or rgb)
        check(ImageIO.write(image, "png", out))
    }.toByteArray()
    val sha256: String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png))
}
