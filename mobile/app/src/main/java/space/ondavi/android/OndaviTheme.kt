package space.ondavi.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily

private val wordmarkFont = FontFamily(Font(R.font.bbh_bartle))
internal val GlassEdge = OndaviColor.divider
internal val SearchIcon = playerIcon("Search", "M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0 -14zM16.5 16.5L21 21", filled = false)
internal val DiscIcon = playerIcon("Library", "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z M12 10a2 2 0 1 0 0 4a2 2 0 0 0 0-4z", filled = false)
private val BackIcon = playerIcon("Back", "M14.5 5l-7 7 7 7", filled = false)

@Composable
internal fun OndaviTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OndaviColor.material,
        typography = OndaviType.material,
        shapes = OndaviShape.material
    ) {
        CompositionLocalProvider(LocalContentColor provides OndaviColor.text) {
            OndaviBackdrop(content)
        }
    }
}

@Composable
private fun OndaviBackdrop(content: @Composable () -> Unit) {
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().drawWithCache {
        val wash = Brush.radialGradient(
            listOf(OndaviColor.ambientGlow, Color.Transparent),
            center = Offset(size.width * 0.16f, size.height * 0.02f),
            radius = size.width * 1.38f
        )
        onDrawBehind {
            drawRect(background)
            drawRect(wash)
        }
    }) {
        content()
    }
}

@Composable
internal fun GlassPanel(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    OndaviGlass(modifier, content = content)
}

@Composable
internal fun GlassDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, color = GlassEdge)
}

@Composable
internal fun OndaviBackButton(onBack: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onBack, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
            Icon(BackIcon, null, Modifier.size(OndaviSpace.smallIcon))
            Text("Back")
        }
    }
}

@Composable
internal fun OndaviWordmark(modifier: Modifier = Modifier) {
    val width = with(LocalDensity.current) { OndaviType.wordmarkStroke.toPx() }
    Text(
        "ONDAVI",
        modifier,
        color = MaterialTheme.colorScheme.onSurface,
        style = TextStyle(
            fontFamily = wordmarkFont,
            fontSize = OndaviType.wordmarkSize,
            lineHeight = OndaviType.wordmarkLine,
            letterSpacing = OndaviType.wordmarkTracking,
            drawStyle = Stroke(width = width)
        ),
        maxLines = 1
    )
}
