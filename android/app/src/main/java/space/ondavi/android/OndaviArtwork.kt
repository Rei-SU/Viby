package space.ondavi.android

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.core.graphics.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Color as PixelColor

private class OndaviArtworkColors(val top: Color, val middle: Color)

private val neutralArtwork = OndaviArtworkColors(OndaviColor.artworkNeutral, OndaviColor.artworkSecondary)

@Composable
internal fun OndaviArtworkWash(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    val palette by produceState(neutralArtwork, bitmap) {
        value = neutralArtwork
        if (bitmap != null) value = withContext(Dispatchers.Default) { bitmap.ondaviPalette() }
    }
    val top by animateColorAsState(palette.top, OndaviMotion.artwork(), label = "Artwork highlight")
    val middle by animateColorAsState(palette.middle, OndaviMotion.artwork(), label = "Artwork shadow")
    Box(modifier.background(Brush.verticalGradient(listOf(top, middle, OndaviColor.ink))))
}

@Composable
internal fun OndaviGlassArtwork(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    Box(modifier) {
        OndaviArtworkWash(bitmap, Modifier.matchParentSize())
        if (bitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Image(
                bitmap.asImageBitmap(), null,
                Modifier.fillMaxSize().blur(OndaviMotion.glassBlur),
                alpha = OndaviColor.glassArtworkOpacity, contentScale = ContentScale.Crop
            )
        }
    }
}

@Composable
internal fun OndaviPlayerAtmosphere(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    Box(modifier.background(OndaviColor.ink)) {
        OndaviArtworkWash(bitmap, Modifier.matchParentSize())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Crossfade(
                bitmap, Modifier.matchParentSize().blur(OndaviMotion.playerBackdropBlur),
                animationSpec = OndaviMotion.artwork(), label = "Player background"
            ) { cover ->
                if (cover != null) {
                    Image(
                        cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        alpha = OndaviColor.playerBackdropOpacity
                    )
                }
            }
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to OndaviColor.playerArtworkTopScrim,
            0.46f to OndaviColor.playerArtworkMiddleScrim,
            1f to OndaviColor.playerArtworkEndScrim
        )))
    }
}

private fun Bitmap.ondaviPalette(): OndaviArtworkColors {
    if (isRecycled) return neutralArtwork
    // Read at most 144 samples. Hardware bitmaps cannot expose individual pixels.
    val sample = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) ?: return neutralArtwork else this
    try {
        val hueWeights = FloatArray(12)
        val strongest = Array(12) { FloatArray(3) }
        val brightest = FloatArray(12)
        val hsv = FloatArray(3)
        for (row in 0 until 12) {
            val y = (2 * row + 1) * sample.height / 24
            for (column in 0 until 12) {
                val x = (2 * column + 1) * sample.width / 24
                val pixel = sample[x, y]
                if (PixelColor.alpha(pixel) < 128) continue
                PixelColor.colorToHSV(pixel, hsv)
                val weight = hsv[1] * hsv[2]
                if (weight < 0.07f) continue
                val hue = ((hsv[0] + 15f) / 30f).toInt() % hueWeights.size
                hueWeights[hue] += weight
                if (weight > brightest[hue]) {
                    brightest[hue] = weight
                    hsv.copyInto(strongest[hue])
                }
            }
        }
        val primary = hueWeights.indices.maxBy { hueWeights[it] }
        if (hueWeights[primary] == 0f) return neutralArtwork
        val alternate = hueWeights.indices.filter { it != primary }.maxBy { hueWeights[it] }
        val secondary = if (hueWeights[alternate] > hueWeights[primary] * 0.28f) alternate else primary
        val top = strongest[primary]
        val middle = strongest[secondary]
        return OndaviArtworkColors(
            Color.hsv(top[0], minOf(top[1], OndaviColor.artworkSaturation), OndaviColor.artworkPeak),
            Color.hsv(middle[0], minOf(middle[1], OndaviColor.artworkSaturation), OndaviColor.artworkFloor)
        )
    } finally {
        if (sample !== this) sample.recycle()
    }
}
