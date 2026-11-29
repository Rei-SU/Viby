package space.ondavi.android

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
@OptIn(UnstableApi::class)
internal fun DiscoveryRail(
    shelf: DiscoveryShelf,
    loader: BitmapLoader,
    onOpen: (CatalogEntry) -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    horizontalPadding: Dp = OndaviSpace.none,
    featured: Boolean = false
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
        BrowseSectionTitle(shelf.title, Modifier.padding(horizontal = horizontalPadding))
        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            items(shelf.entries, key = { "${it.kind.name}:${it.id}" }) { entry ->
                val select = {
                    if (entry.kind == CatalogKind.Song) {
                        val songs = shelf.entries.filter { it.kind == CatalogKind.Song }.map(CatalogEntry::song)
                        onPlay(songs, songs.indexOfFirst { it.id == entry.id })
                    } else onOpen(entry)
                }
                if (featured) FeaturedDiscovery(entry, loader, select)
                else CatalogCard(entry, loader, onOpen = select)
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun FeaturedDiscovery(entry: CatalogEntry, loader: BitmapLoader, onSelect: () -> Unit) {
    val cover by rememberArtwork(entry.artwork, loader)
    Box(
        Modifier.width(OndaviSpace.featureWidth)
            .heightIn(min = OndaviSpace.featureHeight)
            .clip(OndaviShape.glass)
            .background(OndaviColor.elevated)
            .ondaviClickable(role = Role.Button, onClick = onSelect),
        contentAlignment = Alignment.BottomStart
    ) {
        val artwork = cover
        if (artwork != null) {
            Image(artwork.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.matchParentSize().browseField(OndaviColor.violet))
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, 0.4f to Color.Transparent, 1f to OndaviColor.featureScrim
        )))
        Column(
            Modifier.fillMaxWidth().padding(OndaviSpace.medium),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
        ) {
            Text(entry.title, style = OndaviType.section, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.subtitle.isNotBlank()) {
                Text(entry.subtitle, style = OndaviType.secondary, color = OndaviColor.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val moodColors = listOf(
    OndaviColor.marine, OndaviColor.ruby, OndaviColor.amber,
    OndaviColor.violet, OndaviColor.moss, OndaviColor.cobalt
)

@Composable
internal fun MoodRail(moods: List<CatalogEntry>, stacked: Boolean = false, onSelect: (CatalogEntry) -> Unit) {
    val rows = if (stacked) 2 else 1
    Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
        BrowseSectionTitle("Moods and genres", Modifier.padding(horizontal = OndaviSpace.screen))
        LazyRow(
            contentPadding = PaddingValues(horizontal = OndaviSpace.screen),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
        ) {
            items(moods.withIndex().chunked(rows), key = { it.first().value.title }) { group ->
                Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                    group.forEach { (index, mood) ->
                        Box(
                            Modifier.width(OndaviSpace.moodTileWidth).heightIn(min = OndaviSpace.moodTileHeight)
                                .clip(OndaviShape.card).browseField(moodColors[index % moodColors.size])
                                .ondaviClickable(role = Role.Button, onClick = { onSelect(mood) })
                                .padding(OndaviSpace.medium),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(mood.title, style = OndaviType.row)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaybackSettingsScreen(
    settings: PlaybackSettings,
    network: NetworkState,
    canUseRadio: Boolean,
    onBack: () -> Unit,
    onAutoplay: (Boolean) -> Unit,
    onQuality: (AudioQuality) -> Unit,
    onOfflineMode: (Boolean) -> Unit,
    onOpenAccount: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenDevices: (() -> Unit)?,
    onOpenDownloads: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = OndaviSpace.screen)
    ) {
        UtilityHeader("Settings", onBack, Modifier.padding(horizontal = OndaviSpace.medium))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = OndaviSpace.screen),
            verticalArrangement = Arrangement.spacedBy(OndaviSpace.screen)
        ) {
            SettingsPanel {
                SettingsLink("Account", SettingsAccount, onOpenAccount, OndaviColor.violet)
                if (onOpenDevices != null) {
                    GlassDivider()
                    SettingsLink("Devices", SettingsDevices, onOpenDevices, OndaviColor.cobalt)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Playback")
                SettingsPanel {
                    if (canUseRadio) {
                        SettingsToggle(
                            "Autoplay", "Play related songs when the queue ends.", SettingsAutoplay, OndaviColor.marine,
                            settings.autoplay, onAutoplay
                        )
                        GlassDivider()
                    }
                    Column(
                        Modifier.padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
                        verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SettingsBadge(BrowseQualityIcon, OndaviColor.violet)
                            Text("Audio quality", style = OndaviType.row)
                        }
                        if (canUseRadio) {
                            SettingsQualitySelector(settings.quality, onQuality)
                        } else {
                            Text("Audio quality follows the file you open.", style = OndaviType.body, color = OndaviColor.muted)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Offline listening")
                SettingsPanel {
                    SettingsToggle(
                        "Offline mode", "Play downloads, cached songs, and local files.",
                        SettingsOffline, OndaviColor.cobalt,
                        network.forcedOffline, onOfflineMode
                    )
                    if (onOpenDownloads != null) {
                        GlassDivider()
                        SettingsLink("Downloads", SettingsDownload, onOpenDownloads, OndaviColor.moss)
                    }
                }
            }
            if (canUseRadio) PlaybackCacheSettings()
            if (!BuildConfig.DEBUG) SettingsPanel {
                SettingsLink("Updates", SettingsUpdate, onOpenUpdates, OndaviColor.violet)
            }
        }
    }
}

@Composable
private fun SettingsPanel(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OndaviShape.card).background(OndaviColor.raised)) { content() }
}

@Composable
private fun SettingsBadge(icon: ImageVector, tint: Color) {
    Box(
        Modifier.size(OndaviSpace.section).clip(OndaviShape.artwork).background(tint),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(OndaviSpace.icon))
    }
}

@Composable
private fun SettingsQualitySelector(quality: AudioQuality, onQuality: (AudioQuality) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(OndaviShape.artwork).background(OndaviColor.ink).padding(OndaviSpace.half),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.half)
    ) {
        AudioQuality.entries.forEach { mode ->
            val selected = mode == quality
            Row(
                Modifier.weight(1f).heightIn(min = OndaviSpace.touch).clip(OndaviShape.small)
                    .background(if (selected) OndaviColor.elevated else Color.Transparent)
                    .semantics { this.selected = selected }
                    .ondaviClickable(role = Role.RadioButton) { onQuality(mode) }
                    .padding(horizontal = OndaviSpace.small),
                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.half, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) Icon(SettingsCheck, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.text)
                Text(if (mode == AudioQuality.Best) "Best" else "Data Saver", style = OndaviType.action,
                    color = if (selected) OndaviColor.text else OndaviColor.muted)
            }
        }
    }
}

@Composable
private fun SettingsLink(
    label: String, icon: ImageVector, onOpen: () -> Unit, tint: Color,
    subtitle: String? = null, enabled: Boolean = true
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.artwork)
            .ondaviClickable(enabled = enabled, role = Role.Button, onClick = onOpen)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsBadge(icon, tint)
        Column(Modifier.weight(1f)) {
            Text(label, style = OndaviType.row, color = if (enabled) OndaviColor.text else OndaviColor.muted)
            if (subtitle != null) Text(subtitle, style = OndaviType.secondary, color = OndaviColor.muted)
        }
        Icon(BrowseChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted)
    }
}

@Composable
private fun SettingsToggle(
    label: String, detail: String, icon: ImageVector, tint: Color, checked: Boolean, onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.artwork)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small), verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsBadge(icon, tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
            Text(label, style = OndaviType.row)
            Text(detail, style = OndaviType.secondary, color = OndaviColor.muted)
        }
        OndaviToggle(checked, onChange, label)
    }
}

@Composable
private fun PlaybackCacheSettings() {
    val context = LocalContext.current
    val cache = remember(context) { StreamCache.get(context) }
    val scope = rememberCoroutineScope()
    var bytes by remember(cache) { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(cache) {
        try {
            bytes = cache.size()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            bytes = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
        BrowseSectionTitle("Playback cache")
        SettingsPanel {
            SettingsLink(
                "Clear playback cache", SettingsCache, tint = OndaviColor.ruby, enabled = !clearing,
                subtitle = bytes?.let { size -> Formatter.formatShortFileSize(context, size) },
                onOpen = {
                    scope.launch {
                        clearing = true
                        try {
                            cache.clear()
                            bytes = cache.size()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            Toast.makeText(context, "Couldn’t clear the playback cache.", Toast.LENGTH_SHORT).show()
                        } finally {
                            clearing = false
                        }
                    }
                }
            )
        }
    }
}

private val SettingsAccount = playerIcon("Account", "M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8z M5 20v-2a4 4 0 0 1 4-4h6a4 4 0 0 1 4 4v2", filled = false)
private val SettingsDevices = playerIcon("Devices", "M3 5h13v10H3z M5 19h5 M15 9h6v11h-6z", filled = false)
private val SettingsDownload = playerIcon("Downloads", "M12 3v13m-4-4 4 4 4-4 M5 17v3h14v-3", filled = false)
private val SettingsUpdate = playerIcon("Updates", "M20 10a8 8 0 1 0 0 4 M20 4v6h-6", filled = false)
private val SettingsAutoplay = playerIcon("Autoplay", "M4 6h9M4 12h6M4 18h8M15 9l6 3-6 3z", filled = false)
private val SettingsCheck = playerIcon("Selected", "M5 12l4 4L19 6", filled = false)
private val SettingsOffline = playerIcon("Offline mode", "M4 9c5-4 11-4 16 0M7 13c3-3 7-3 10 0m-7 3c1-1 3-1 4 0M12 20h0.1M3 3l18 18", filled = false)
private val SettingsCache = playerIcon("Playback cache", "M4 6h16M8 6V4h8v2M6 6l1 14h10l1-14M10 10v6m4-6v6", filled = false)
