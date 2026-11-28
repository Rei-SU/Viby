package space.ondavi.android

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
    horizontalPadding: Dp = OndaviSpace.none
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
        BrowseSectionTitle(shelf.title, Modifier.padding(horizontal = horizontalPadding))
        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium)
        ) {
            items(shelf.entries, key = { "${it.kind.name}:${it.id}" }) { entry ->
                CatalogCard(entry, loader) {
                    if (entry.kind == CatalogKind.Song) {
                        val songs = shelf.entries.filter { it.kind == CatalogKind.Song }.map(CatalogEntry::song)
                        onPlay(songs, songs.indexOfFirst { it.id == entry.id })
                    } else onOpen(entry)
                }
            }
        }
    }
}

@Composable
internal fun MoodRail(moods: List<CatalogEntry>, onSelect: (CatalogEntry) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)) {
        BrowseSectionTitle("Moods and genres")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
            items(moods, key = CatalogEntry::title) { mood ->
                OndaviAction(mood.title, { onSelect(mood) }, primary = false)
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
                SettingsLink("Account", SettingsAccount, onOpenAccount)
                if (onOpenDevices != null) {
                    GlassDivider()
                    SettingsLink("Devices", SettingsDevices, onOpenDevices)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(OndaviSpace.small)) {
                BrowseSectionTitle("Playback")
                SettingsPanel {
                    if (canUseRadio) {
                        SettingsToggle(
                            "Autoplay", "Play related songs when the queue ends.", settings.autoplay, onAutoplay
                        )
                        GlassDivider()
                    }
                    Column(
                        Modifier.padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
                        verticalArrangement = Arrangement.spacedBy(OndaviSpace.half)
                    ) {
                        Text("Audio quality", style = OndaviType.row)
                        if (canUseRadio) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
                            ) {
                                AudioQuality.entries.forEach { choice ->
                                    OndaviChip(
                                        if (choice == AudioQuality.Best) "Best" else "Data Saver",
                                        settings.quality == choice, { onQuality(choice) }
                                    )
                                }
                            }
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
                        network.forcedOffline, onOfflineMode
                    )
                    if (onOpenDownloads != null) {
                        GlassDivider()
                        SettingsLink("Downloads", SettingsDownload, onOpenDownloads)
                    }
                }
            }
            if (canUseRadio) PlaybackCacheSettings()
            if (!BuildConfig.DEBUG) SettingsPanel {
                SettingsLink("Updates", SettingsUpdate, onOpenUpdates)
            }
        }
    }
}

@Composable
private fun SettingsPanel(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OndaviShape.card).background(OndaviColor.raised)) { content() }
}

@Composable
private fun SettingsLink(label: String, icon: ImageVector, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.artwork).clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(OndaviSpace.large).clip(OndaviShape.small).background(OndaviColor.elevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(OndaviSpace.smallIcon))
        }
        Text(label, Modifier.weight(1f), style = OndaviType.row)
        Icon(SettingsChevron, null, Modifier.size(OndaviSpace.smallIcon), tint = OndaviColor.muted)
    }
}

@Composable
private fun SettingsToggle(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = OndaviSpace.artwork)
            .padding(horizontal = OndaviSpace.medium, vertical = OndaviSpace.small),
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.medium), verticalAlignment = Alignment.CenterVertically
    ) {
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
        UtilityPanel {
            bytes?.let { size -> Text(Formatter.formatShortFileSize(context, size), style = OndaviType.row) }
            OndaviAction("Clear playback cache", enabled = !clearing, primary = false, onClick = {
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
            })
        }
    }
}

private val SettingsAccount = playerIcon("Account", "M12 4a4 4 0 1 0 0 8a4 4 0 1 0 0-8z M5 20v-2a4 4 0 0 1 4-4h6a4 4 0 0 1 4 4v2", filled = false)
private val SettingsDevices = playerIcon("Devices", "M3 5h13v10H3z M5 19h5 M15 9h6v11h-6z", filled = false)
private val SettingsDownload = playerIcon("Downloads", "M12 3v13m-4-4 4 4 4-4 M5 17v3h14v-3", filled = false)
private val SettingsUpdate = playerIcon("Updates", "M20 10a8 8 0 1 0 0 4 M20 4v6h-6", filled = false)
private val SettingsChevron = playerIcon("Open", "M9 5l7 7-7 7", filled = false)
