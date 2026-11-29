package space.ondavi.android

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException

@Composable
internal fun ArtistCredits(
    artist: String,
    artists: List<CatalogLink>,
    onOpen: ((CatalogEntry) -> Unit)?,
    maxLines: Int = Int.MAX_VALUE,
    suffix: String = "",
    style: TextStyle = LocalTextStyle.current
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (artists.isEmpty() || onOpen == null) {
        val label = listOf(artist, suffix).filter(String::isNotBlank).joinToString(" · ")
        if (label.isNotBlank()) Text(label, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val credits = buildAnnotatedString {
        artists.forEachIndexed { index, artist ->
            if (index > 0) append(", ")
            withLink(LinkAnnotation.Clickable(
                tag = artist.id.ifBlank { artist.title },
                styles = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)),
                linkInteractionListener = { onOpen(artist.entry(CatalogKind.Artist)) }
            )) { append(artist.title) }
        }
        if (suffix.isNotBlank()) append(" · $suffix")
    }
    Text(credits, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun TrackNavigationMenu(
    song: Song, onOpen: ((CatalogEntry) -> Unit)?, close: () -> Unit,
    onRadio: ((Song) -> Unit)? = null
) {
    if (onOpen == null || !catalogSongId.matches(song.id)) return
    DropdownMenuItem(text = { Text("Song details") }, onClick = {
        close()
        onOpen(song.catalogEntry())
    })
    if (onRadio != null) DropdownMenuItem(text = { Text("Start radio") }, onClick = {
        close()
        onRadio(song)
    })
    song.metadata.album?.takeIf { it.id.isNotBlank() }?.let { album ->
        DropdownMenuItem(text = { Text("Go to album") }, onClick = {
            close()
            onOpen(album.entry(CatalogKind.Album))
        })
    }
    song.metadata.artists.forEach { artist ->
        DropdownMenuItem(text = { Text("Go to ${artist.title}") }, onClick = {
            close()
            onOpen(artist.entry(CatalogKind.Artist))
        })
    }
}

@Composable
@OptIn(UnstableApi::class)
internal fun TrackDetailsScreen(
    original: Song,
    load: suspend (Song) -> TrackDetails,
    favorites: Set<String>,
    loader: BitmapLoader,
    actions: LibraryActions,
    onBack: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlayRelated: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var details by remember(original) { mutableStateOf<TrackDetails?>(null) }
    var error by remember(original) { mutableStateOf(false) }
    var attempt by remember(original) { mutableIntStateOf(0) }
    LaunchedEffect(original, attempt) {
        error = false
        try {
            details = load(original)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    val song = details?.song ?: original
    val related = details?.related.orEmpty()
    val artwork by rememberArtwork(song.artwork ?: original.artwork, loader)
    CatalogDetailLayout(song.title, artwork, onBack, modifier) {
        item("track") {
            CatalogHero(song.title, artwork, artworkSize = OndaviSpace.songCover) {
                ArtistCredits(song.artist, song.metadata.artists, actions.openCatalog, style = OndaviType.trackArtist)
                song.metadata.durationMs?.let { duration ->
                    Text(elapsed(duration), color = OndaviColor.muted, style = OndaviType.secondary)
                }
                song.metadata.album?.takeIf { it.id.isNotBlank() }?.let { album ->
                    TextButton(
                        onClick = { actions.openCatalog?.invoke(album.entry(CatalogKind.Album)) },
                        contentPadding = PaddingValues(horizontal = OndaviSpace.none, vertical = OndaviSpace.small)
                    ) {
                        Text("Album · ${album.title}", style = OndaviType.action)
                    }
                }
                TrackDetailActions(song, song.id in favorites, actions, { onPlay(song) })
            }
        }
        item("related-header") {
            CatalogSectionHeading("Related songs")
            when {
                error -> CatalogStatus("Couldn’t load related songs.", "Retry", { attempt++ })
                details == null -> OndaviSkeleton("Loading related songs", Modifier.padding(OndaviSpace.screen))
                related.isEmpty() -> CatalogStatus("No related songs found.")
            }
        }
        itemsIndexed(related, key = { _, track -> track.id }) { index, track ->
            SongRow(track, track.id in favorites, loader, actions, { onPlayRelated(related, index) })
        }
    }
}

@Composable
private fun TrackDetailActions(song: Song, liked: Boolean, actions: LibraryActions, onPlay: () -> Unit) {
    val playable = actions.playable(song)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OndaviSpace.small)
    ) {
        OndaviAction("Play", onPlay, Modifier.weight(1f), enabled = playable)
        FavoriteButton(liked) { actions.toggleFavorite(song) }
        TrackMenu { close ->
            DropdownMenuItem(text = { Text("Play next") }, enabled = playable, onClick = {
                close()
                actions.enqueue(song, true)
            })
            DropdownMenuItem(text = { Text("Add to queue") }, enabled = playable, onClick = {
                close()
                actions.enqueue(song, false)
            })
            DropdownMenuItem(text = { Text("Add to playlist") }, onClick = {
                close()
                actions.addToPlaylist(song)
            })
            DownloadSongMenu(song, actions.downloads, close)
            actions.startRadio?.let { startRadio ->
                DropdownMenuItem(text = { Text("Start radio") }, onClick = {
                    close()
                    startRadio(song)
                })
            }
        }
    }
}
