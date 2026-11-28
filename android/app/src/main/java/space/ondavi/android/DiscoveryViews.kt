package space.ondavi.android

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    horizontalPadding: Int = 0
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            shelf.title, Modifier.padding(horizontal = horizontalPadding.dp),
            style = MaterialTheme.typography.titleLarge
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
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
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Moods and genres", style = MaterialTheme.typography.titleLarge)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(moods, key = CatalogEntry::title) { mood ->
                OutlinedButton(onClick = { onSelect(mood) }) { Text(mood.title) }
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
    modifier: Modifier = Modifier
) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OndaviBackButton(onBack, Modifier.padding(horizontal = 10.dp))
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }
        GlassPanel(Modifier.fillMaxWidth().padding(18.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onOpenAccount) { Text("Account") }
                if (onOpenDevices != null) OutlinedButton(onClick = onOpenDevices) { Text("Devices") }
                if (!BuildConfig.DEBUG) OutlinedButton(onClick = onOpenUpdates) { Text("Updates") }
                GlassDivider()
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Offline mode", style = MaterialTheme.typography.titleMedium)
                        Text("Play downloads, cached songs, and local files.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = network.forcedOffline, onCheckedChange = onOfflineMode,
                        modifier = Modifier.semantics { contentDescription = "Offline mode" }
                    )
                }
                GlassDivider()
                Text("Playback", style = MaterialTheme.typography.titleLarge)
                if (canUseRadio) {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Autoplay", style = MaterialTheme.typography.titleMedium)
                            Text("Play related songs when the queue ends.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.autoplay, onCheckedChange = onAutoplay,
                            modifier = Modifier.semantics { contentDescription = "Autoplay" }
                        )
                    }
                    GlassDivider()
                    Text("Audio quality", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioQuality.entries.forEach { choice ->
                            FilterChip(
                                selected = settings.quality == choice,
                                onClick = { onQuality(choice) },
                                label = { Text(if (choice == AudioQuality.Best) "Best" else "Data Saver") }
                            )
                        }
                    }
                    GlassDivider()
                    PlaybackCacheSettings()
                } else {
                    Text("Audio quality follows the file you open.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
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
    Text("Playback cache", style = MaterialTheme.typography.titleMedium)
    bytes?.let { size -> Text(Formatter.formatShortFileSize(context, size), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    OutlinedButton(enabled = !clearing, onClick = {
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
    }) { Text("Clear playback cache") }
}
