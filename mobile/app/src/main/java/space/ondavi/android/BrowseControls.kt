package space.ondavi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

internal val BrowseChevron = playerIcon("Open", "M9 6l6 6-6 6", filled = false)
internal val BrowseQualityIcon =
    playerIcon("Audio quality", "M4 9v6m4-9v12m4-15v18m4-15v12m4-9v6", filled = false)
internal val BrowseFileIcon =
    playerIcon("Open audio", "M3 6h6l2 3h10v11H3zM11 16l5-2v-3l-5 2v5", filled = false)

@Composable
internal fun BrowseActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier.heightIn(min = OndaviSpace.libraryActionHeight).clip(OndaviShape.card)
            .browseField(tint).ondaviClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(OndaviSpace.medium)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
            Icon(icon, null, Modifier.size(OndaviSpace.icon), tint = if (enabled) OndaviColor.text else OndaviColor.muted)
            Text(label, style = OndaviType.row, color = if (enabled) OndaviColor.text else OndaviColor.muted)
        }
        Icon(BrowseChevron, null, Modifier.align(Alignment.TopEnd).size(OndaviSpace.smallIcon), tint = OndaviColor.muted)
    }
}

@Composable
internal fun BrowseFilter(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = OndaviSpace.touch).clip(OndaviShape.control)
            .background(if (selected) OndaviColor.accent else OndaviColor.raised)
            .semantics { this.selected = selected }
            .ondaviClickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = OndaviType.action, color = if (selected) OndaviColor.ink else OndaviColor.muted)
    }
}

@Composable
internal fun BrowseTrailingAction(label: String, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = OndaviSpace.touch).clip(OndaviShape.control)
            .ondaviClickable(role = Role.Button, onClick = onClick).padding(horizontal = OndaviSpace.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.half)
    ) {
        Text(label, style = OndaviType.action)
        Icon(BrowseChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted)
    }
}

internal fun Modifier.browseField(tint: Color): Modifier = drawWithCache {
    val highlight = Offset(size.width, size.height * 0.05f)
    val wash = Brush.linearGradient(listOf(tint, OndaviColor.raised), end = Offset(0f, size.height * 1.7f))
    val trackWidth = OndaviSpace.line.toPx()
    onDrawBehind {
        drawRect(wash)
        for (ring in 1..4) {
            drawCircle(OndaviColor.artworkShine, radius = size.minDimension * (0.28f + ring * 0.11f),
                center = highlight, style = Stroke(trackWidth))
        }
    }
}
