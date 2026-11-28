package space.ondavi.android

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun OndaviAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    destructive: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val target = modifier.touchTarget().ondaviPress(interaction)
    if (primary) {
        Button(
            onClick, target, enabled, shape = OndaviShape.control, interactionSource = interaction,
            colors = if (destructive) androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = OndaviColor.danger, contentColor = OndaviColor.ink
            ) else androidx.compose.material3.ButtonDefaults.buttonColors()
        ) {
            Text(label, style = OndaviType.action)
        }
    } else {
        OutlinedButton(
            onClick, target, enabled, shape = OndaviShape.control,
            border = BorderStroke(OndaviSpace.line, OndaviColor.outline),
            interactionSource = interaction
        ) {
            Text(label, style = OndaviType.action)
        }
    }
}

@Composable
internal fun OndaviIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    selected: Boolean = false,
    iconSize: Dp = OndaviSpace.icon,
    tint: Color = OndaviColor.text
) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick, modifier.touchTarget().ondaviPress(interaction), enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = when {
                primary -> OndaviColor.accent
                selected -> OndaviColor.lyricEmphasis
                else -> Color.Transparent
            },
            contentColor = if (primary) OndaviColor.ink else tint,
            disabledContainerColor = if (primary) OndaviColor.high else Color.Transparent
        ),
        interactionSource = interaction
    ) {
        Icon(icon, label, Modifier.size(iconSize))
    }
}

@Composable
internal fun OndaviGlass(
    modifier: Modifier = Modifier,
    artwork: Bitmap? = null,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.clip(OndaviShape.glass).border(OndaviSpace.line, OndaviColor.divider, OndaviShape.glass)) {
        if (artwork == null) {
            Box(Modifier.matchParentSize().background(
                Brush.verticalGradient(listOf(OndaviColor.glassTop, OndaviColor.glassBottom))
            ))
        } else {
            OndaviGlassArtwork(artwork, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(OndaviColor.glassTint))
        }
        content()
    }
}

@Composable
internal fun OndaviCover(
    artwork: Bitmap?,
    modifier: Modifier = Modifier,
    shape: Shape = OndaviShape.artwork
) {
    Crossfade(
        artwork, modifier.clip(shape).background(OndaviColor.elevated),
        animationSpec = OndaviMotion.artwork(), label = "Cover artwork"
    ) { cover ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (cover == null) {
                Icon(DiscIcon, null, Modifier.size(OndaviSpace.icon), tint = OndaviColor.muted)
            } else {
                Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}

@Composable
internal fun OndaviMediaRow(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    artwork: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val interaction = remember { MutableInteractionSource() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = OndaviSpace.row).clip(OndaviShape.artwork)
                .ondaviPress(interaction)
                .clickable(interaction, indication = LocalIndication.current,
                    enabled = enabled, role = Role.Button, onClick = onOpen)
                .padding(horizontal = OndaviSpace.small, vertical = OndaviSpace.small),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(OndaviSpace.artwork), propagateMinConstraints = true) { artwork() }
            OndaviMediaText(title, subtitle, Modifier.weight(1f))
        }
        actions()
    }
}

@Composable
internal fun OndaviMediaCard(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier.touchTarget().clip(OndaviShape.card).ondaviPress(interaction)
            .clickable(interaction, indication = LocalIndication.current,
                role = Role.Button, onClick = onOpen)
            .padding(OndaviSpace.small),
        verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), propagateMinConstraints = true) { artwork() }
        OndaviMediaText(title, subtitle)
    }
}

@Composable
internal fun OndaviMediaText(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
        Text(title, style = OndaviType.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = OndaviType.secondary, color = OndaviColor.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun OndaviChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    FilterChip(
        selected, onClick, { Text(label, style = OndaviType.action) },
        modifier.touchTarget().ondaviPress(interaction),
        shape = OndaviShape.control,
        interactionSource = interaction,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = OndaviColor.raised, labelColor = OndaviColor.muted,
            selectedContainerColor = OndaviColor.accent, selectedLabelColor = OndaviColor.ink
        )
    )
}

@Composable
internal fun OndaviSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Search music",
    enabled: Boolean = true
) {
    OutlinedTextField(
        value, onValueChange, modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
        label = { Text(label) }, leadingIcon = { Icon(SearchIcon, null, Modifier.size(OndaviSpace.icon)) },
        shape = OndaviShape.card, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = OndaviColor.accent, unfocusedBorderColor = OndaviColor.outline,
            focusedContainerColor = OndaviColor.raised, unfocusedContainerColor = OndaviColor.raised
        )
    )
}

@Composable
internal fun OndaviProgress(fraction: Float, label: String, modifier: Modifier = Modifier) {
    val position = fraction.coerceIn(0f, 1f)
    OndaviProgressTrack(position, modifier.fillMaxWidth().semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
    })
}

@Composable
private fun OndaviProgressTrack(fraction: Float, modifier: Modifier, enabled: Boolean = true) {
    Box(modifier.clip(OndaviShape.control).background(OndaviColor.high).height(OndaviSpace.sliderTrack)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
            .background(if (enabled) OndaviColor.accent else OndaviColor.outline))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OndaviSlider(
    value: Float,
    onChange: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onCommit: (() -> Unit)? = null
) {
    Slider(
        value, onChange, modifier.fillMaxWidth().heightIn(min = OndaviSpace.touch)
            .semantics { contentDescription = label },
        enabled = enabled, valueRange = range, onValueChangeFinished = onCommit,
        thumb = {
            Box(Modifier.size(OndaviSpace.sliderThumb).clip(OndaviShape.control)
                .background(if (enabled) OndaviColor.accent else OndaviColor.outline))
        },
        track = { state ->
            val width = range.endInclusive - range.start
            val fraction = if (width > 0f) (state.value - range.start) / width else 0f
            OndaviProgressTrack(fraction, Modifier.fillMaxWidth(), enabled)
        }
    )
}

@Composable
internal fun OndaviToggle(checked: Boolean, onChange: (Boolean) -> Unit, label: String, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    Switch(
        checked, onChange, Modifier.touchTarget().ondaviPress(interaction).semantics { contentDescription = label },
        enabled = enabled, interactionSource = interaction
    )
}

internal data class OndaviDestination(val label: String, val icon: ImageVector)

@Composable
internal fun OndaviNavigation(destinations: List<OndaviDestination>, selected: Int, onSelect: (Int) -> Unit) {
    NavigationBar(containerColor = OndaviColor.ink, tonalElevation = OndaviSpace.none) {
        destinations.forEachIndexed { index, item ->
            val interaction = remember { MutableInteractionSource() }
            NavigationBarItem(
                selected = selected == index, onClick = { onSelect(index) },
                icon = { Icon(item.icon, null, Modifier.size(OndaviSpace.icon).ondaviPress(interaction)) },
                interactionSource = interaction,
                label = { Text(item.label, style = OndaviType.caption) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = OndaviColor.text, selectedTextColor = OndaviColor.text,
                    indicatorColor = OndaviColor.elevated, unselectedIconColor = OndaviColor.muted,
                    unselectedTextColor = OndaviColor.muted
                )
            )
        }
    }
}

@Composable
internal fun OndaviPlaybackBar(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: Bitmap? = null,
    openLabel: String? = null,
    coverModifier: Modifier = Modifier,
    controls: @Composable RowScope.() -> Unit
) {
    OndaviGlass(modifier.fillMaxWidth(), artwork) {
        Row(
            Modifier.fillMaxWidth().padding(end = OndaviSpace.small),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier.weight(1f).heightIn(min = OndaviSpace.play).ondaviPress(interaction)
                    .clickable(interaction, LocalIndication.current, onClickLabel = openLabel,
                        role = Role.Button, onClick = onOpen)
                    .padding(OndaviSpace.small),
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OndaviCover(artwork, coverModifier.size(OndaviSpace.touch))
                OndaviMediaText(title, subtitle, Modifier.weight(1f))
            }
            controls()
        }
    }
}

@Composable
internal fun OndaviTransport(
    playIcon: ImageVector,
    playLabel: String,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    previousIcon: ImageVector,
    nextIcon: ImageVector,
    canSkipNext: Boolean
) {
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OndaviSpace.large, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OndaviIconButton(previousIcon, "Previous", onPrevious)
        OndaviIconButton(playIcon, playLabel, onPlayPause, Modifier.size(OndaviSpace.play), primary = true)
        OndaviIconButton(nextIcon, "Next", onNext, enabled = canSkipNext)
    }
}

@Composable
internal fun OndaviModal(
    title: String,
    onDismiss: () -> Unit,
    fullScreen: Boolean = false,
    content: @Composable () -> Unit
) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val bounds = if (fullScreen) Modifier.fillMaxSize() else Modifier.widthIn(max = OndaviSpace.dialogWidth)
            .fillMaxWidth().padding(horizontal = OndaviSpace.screen)
        Box(bounds.safeDrawingPadding().ondaviSheetEntry().clip(OndaviShape.sheet).background(OndaviColor.raised)
            .semantics { paneTitle = title }) {
            content()
        }
    }
}

@Composable
internal fun OndaviActionDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable () -> Unit
) {
    OndaviModal(title, onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(OndaviSpace.screen),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            Text(title, style = OndaviType.section)
            content()
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small, Alignment.End)
            ) {
                OndaviAction("Cancel", onDismiss, primary = false)
                OndaviAction(confirmLabel, onConfirm, enabled = enabled, destructive = destructive)
            }
        }
    }
}

private fun Modifier.touchTarget() = sizeIn(minWidth = OndaviSpace.touch, minHeight = OndaviSpace.touch)

@Composable
internal fun Modifier.ondaviClickable(
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return ondaviPress(interaction).clickable(
        interaction, LocalIndication.current, enabled, onClickLabel, role, onClick
    )
}

@Composable
private fun Modifier.ondaviPress(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) OndaviMotion.PressedScale else 1f, OndaviMotion.press(), label = "Pressed"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
