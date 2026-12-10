package com.transfer.flash.ui.orgs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.transfer.flash.ui.avatar.flashAvatarColorsFor
import com.transfer.flash.ui.chat.FlashMediaViewerMath
import com.transfer.flash.ui.shims.rememberFlashImageDecoder
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Finds the cached file of a verified logo: `(slug, logoSha256) -> path`, or null when there is none to show. */
public typealias FlashOrgLogoFiles = suspend (slug: String, logoSha256: String) -> String?

/**
 * An organisation's tile (UI-080): the verified logo, or the first letter of its name on the avatar colour of its slug.
 * Corners are a quarter of [size] (10dp at 40dp, 14dp at 56dp). Decoration only: the row or title next to it is read.
 */
@Composable
public fun FlashOrgLogo(
    name: String,
    slug: String,
    logoSha256: String?,
    logoFiles: FlashOrgLogoFiles,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val decoder = rememberFlashImageDecoder()
    val bitmap by produceState<ImageBitmap?>(null, slug, logoSha256) {
        value = logoSha256?.let { sha ->
            withContext(Dispatchers.IO) {
                logoFiles(slug, sha)?.let { path ->
                    decoder.decode(
                        source = path,
                        isVideo = false,
                        maxLongEdge = LOGO_DECODE_PX,
                        memoize = true,
                        computeInSampleSize = FlashMediaViewerMath::computeInSampleSize,
                    )
                }
            }
        }
    }
    val shape = RoundedCornerShape(size / 4)
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.size(size).clip(shape).background(FlashTheme.colors.backgroundSurfaceSubtle).clearAndSetSemantics { },
        )
    } else {
        val (bg, fg) = flashAvatarColorsFor(slug)
        Box(modifier.size(size).clip(shape).background(bg).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            val fs = (size.value * 0.36f).sp
            FlashText(
                FlashOrgJoinMath.initial(name),
                style = FlashTheme.typography.bodyEmphasis.copy(fontSize = fs, lineHeight = fs),
                color = fg,
                maxLines = 1,
            )
        }
    }
}

/** The master stores 256 px logos (§10.7); decoding at that size keeps every tile sharp up to 64dp at 4x. */
private const val LOGO_DECODE_PX = 256
