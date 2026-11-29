package space.ondavi.android

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign

@Composable
internal fun OndaviMessage(
    title: String,
    detail: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    error: Boolean = false
) {
    Column(
        modifier.fillMaxWidth().padding(OndaviSpace.screen),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(OndaviSpace.artwork).clip(OndaviShape.card).background(OndaviColor.elevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(OndaviSpace.icon), tint = if (error) OndaviColor.danger else OndaviColor.text)
        }
        Column(
            modifier = if (error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, Modifier.semantics { heading() }, style = OndaviType.section, textAlign = TextAlign.Center)
            if (detail.isNotBlank()) {
                Text(detail, color = OndaviColor.muted, style = OndaviType.body, textAlign = TextAlign.Center)
            }
        }
        if (actionLabel != null && onAction != null) OndaviAction(actionLabel, onAction, primary = false)
    }
}

@Composable
internal fun OndaviSkeleton(
    label: String,
    modifier: Modifier = Modifier,
    rows: Int = 3,
    animate: Boolean = true
) {
    val sweep: () -> Float = if (animate && ValueAnimator.areAnimatorsEnabled()) {
        val phase = rememberInfiniteTransition(label = "Loading")
        val progress = phase.animateFloat(-1f, 2f, infiniteRepeatable(OndaviMotion.shimmer()), label = "Shimmer")
        val readProgress: () -> Float = { progress.value }
        readProgress
    } else {
        { -1f }
    }
    Column(
        modifier.fillMaxWidth().semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
    ) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(OndaviSpace.artwork).clip(OndaviShape.artwork).skeletonFill(sweep))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    Box(Modifier.fillMaxWidth(0.66f).height(OndaviSpace.skeletonLine).clip(OndaviShape.small).skeletonFill(sweep))
                    Box(Modifier.fillMaxWidth(0.42f).height(OndaviSpace.skeletonLine).clip(OndaviShape.small).skeletonFill(sweep))
                }
            }
        }
    }
}

private fun Modifier.skeletonFill(sweep: () -> Float): Modifier = drawWithCache {
    val center = sweep() * size.width
    val span = size.width / 2
    val brush = Brush.linearGradient(
        listOf(OndaviColor.elevated, OndaviColor.skeletonHighlight, OndaviColor.elevated),
        start = Offset(center - span, 0f), end = Offset(center + span, size.height)
    )
    onDrawBehind { drawRect(brush) }
}
