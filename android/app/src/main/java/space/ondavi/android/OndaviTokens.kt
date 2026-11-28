package space.ondavi.android

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object OndaviSpace {
    const val LyricAnchorFraction = 0.28f
    val none = 0.dp
    val line = 1.dp
    val half = 4.dp
    val small = 8.dp
    val medium = 16.dp
    val screen = 24.dp
    val large = 32.dp
    val section = 40.dp
    val touch = 48.dp
    val artwork = 56.dp
    val row = 72.dp
    val play = 64.dp
    val icon = 24.dp
    val smallIcon = 16.dp
    val sliderTrack = 4.dp
    val sliderThumb = 12.dp
    val lyricMarker = 2.dp
    val skeletonLine = 12.dp
    val dialogWidth = 480.dp
    val playerCoverMax = 384.dp
    val playerCoverGutter = 22.dp
    val playerControlGutter = 28.dp
    val playerPlayGlyph = 38.dp
    val playerSkipGlyph = 28.dp
    val playerToolSize = 52.dp
    val lyricFade = 36.dp
    val pickerListMax = 288.dp
    val notesMaxHeight = 400.dp
    val railCard = 128.dp
    val catalogLookupCover = 144.dp
    val artistCover = 184.dp
    val libraryCover = 192.dp
    val songCover = 200.dp
    val releaseCover = 240.dp
    val reorderEdge = 64.dp
    val featureWidth = 288.dp
    val featureHeight = 216.dp
    val homeCoverWidth = 168.dp
    val moodTileWidth = 156.dp
    val moodTileHeight = 86.dp
    val libraryActionHeight = 88.dp
}

internal object OndaviShape {
    val small = RoundedCornerShape(8.dp)
    val artwork = RoundedCornerShape(12.dp)
    val card = RoundedCornerShape(16.dp)
    val glass = RoundedCornerShape(24.dp)
    val sheet = RoundedCornerShape(28.dp)
    val control = CircleShape
    val material = Shapes(small = small, medium = artwork, large = card, extraLarge = sheet)
}

internal object OndaviColor {
    // Match the window background in res/values/themes.xml during cold launch.
    val ink = Color(0xff0b0b0f)
    val raised = Color(0xff18181e)
    val elevated = Color(0xff24242c)
    val high = Color(0xff303039)
    val text = Color(0xfff5f5f7)
    val muted = Color(0xffb4b4bf)
    val accent = Color(0xfffafafc)
    val outline = Color(0xff82828f)
    val divider = Color.White.copy(alpha = 0.14f)
    val glassTop = Color(0xc926262e)
    val glassBottom = Color(0xeb111116)
    val glassTint = Color(0xb817171e)
    val danger = Color(0xffffa7aa)
    val artworkNeutral = Color(0xff282830)
    val artworkSecondary = Color(0xff181820)
    const val artworkSaturation = 0.78f
    // Cap the wash and glass composite so muted text keeps contrast over bright covers.
    const val artworkPeak = 0.265f
    const val artworkFloor = 0.17f
    const val glassArtworkOpacity = 0.42f
    val skeletonHighlight = Color(0xff454551)
    val ambientGlow = Color.White.copy(alpha = 0.065f)
    val lyricEmphasis = Color.White.copy(alpha = 0.085f)
    val lyricInactive = Color(0xffb5b4c0)
    val lyricPast = Color(0xff9796a3)
    val playerGlass = Color(0xa314151d)
    val playerPanelBottom = Color(0xf10b0c11)
    val playerArtworkTopScrim = Color(0x94101119)
    val playerArtworkMiddleScrim = Color(0xad101119)
    val playerArtworkEndScrim = Color(0xf00b0b10)
    const val playerBackdropOpacity = 0.72f
    val featureScrim = Color(0xf3131621)
    val violet = Color(0xff392b5d)
    val marine = Color(0xff164e61)
    val ruby = Color(0xff702e48)
    val amber = Color(0xff744421)
    val moss = Color(0xff2a5648)
    val cobalt = Color(0xff2d4380)
    val artworkShine = Color.White.copy(alpha = 0.25f)

    val material = darkColorScheme(
        primary = accent, onPrimary = ink,
        primaryContainer = high, onPrimaryContainer = text,
        secondary = muted, onSecondary = ink,
        secondaryContainer = elevated, onSecondaryContainer = text,
        tertiary = muted, onTertiary = ink,
        tertiaryContainer = high, onTertiaryContainer = text,
        background = ink, onBackground = text,
        surface = Color(0xff141419), onSurface = text, onSurfaceVariant = muted,
        surfaceVariant = elevated, surfaceContainerLowest = ink,
        surfaceContainerLow = Color(0xff15151a), surfaceContainer = raised,
        surfaceContainerHigh = elevated, surfaceContainerHighest = high,
        inverseSurface = text, inverseOnSurface = ink, inversePrimary = high,
        surfaceTint = Color.Transparent, outline = outline, outlineVariant = high,
        error = danger, errorContainer = Color(0xff421f27), onError = Color(0xff470e18),
        onErrorContainer = Color(0xffffdadd)
    )
}

internal object OndaviType {
    private fun text(size: Int, line: Int, weight: FontWeight, tracking: Float = 0f) = TextStyle(
        fontFamily = FontFamily.SansSerif, fontSize = size.sp, lineHeight = line.sp,
        fontWeight = weight, letterSpacing = tracking.sp
    )

    val display = text(48, 52, FontWeight.Bold, -1.8f)
    val screen = text(36, 42, FontWeight.Bold, -1.15f)
    val section = text(23, 28, FontWeight.SemiBold, -0.45f)
    val trackTitle = text(30, 34, FontWeight.Bold, -0.8f)
    val playerTitle = text(25, 30, FontWeight.Bold, -0.55f)
    val trackArtist = text(17, 24, FontWeight.Normal)
    val lyric = text(34, 42, FontWeight.Bold, -0.9f)
    val row = text(16, 22, FontWeight.Medium)
    val body = text(15, 22, FontWeight.Normal)
    val secondary = text(13, 18, FontWeight.Normal)
    val caption = text(12, 16, FontWeight.Medium, 0.1f)
    val action = text(14, 20, FontWeight.SemiBold, 0.1f)
    val wordmarkSize = 15.sp
    val wordmarkLine = 20.sp
    val wordmarkTracking = 2.sp
    val wordmarkStroke = 0.9.dp

    val material = Typography(
        displayLarge = display, displayMedium = screen, displaySmall = trackTitle,
        headlineLarge = screen, headlineMedium = trackTitle, headlineSmall = section,
        titleLarge = section, titleMedium = row, titleSmall = row,
        bodyLarge = trackArtist, bodyMedium = body, bodySmall = secondary,
        labelLarge = action, labelMedium = caption, labelSmall = caption
    )
}

internal object OndaviMotion {
    private val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private val emphasized = CubicBezierEasing(0.2f, 0.75f, 0.2f, 1f)
    private const val screenMs = 260
    private const val sheetMs = 340
    private const val playerMs = 420
    private const val pressMs = 100
    private const val artworkMs = 300
    private const val lyricMs = 340
    private const val shimmerMs = 1_300
    const val PressedScale = 0.975f
    val glassBlur = 32.dp
    val playerBackdropBlur = 60.dp

    fun <T> screen() = tween<T>(screenMs, easing = standard)
    fun <T> sheet() = tween<T>(sheetMs, easing = emphasized)
    fun <T> player() = tween<T>(playerMs, easing = emphasized)
    fun <T> press() = tween<T>(pressMs, easing = standard)
    fun <T> artwork() = tween<T>(artworkMs, easing = standard)
    fun <T> lyric() = tween<T>(lyricMs, easing = emphasized)
    fun <T> shimmer() = tween<T>(shimmerMs, easing = LinearEasing)
}
