package space.ondavi.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.Normalizer
import kotlin.math.abs

internal enum class ImportService(val label: String) {
    Spotify("Spotify"), Apple("Apple Music"), Deezer("Deezer"), YouTube("YouTube Music"), SoundCloud("SoundCloud")
}

internal data class ImportedTrack(
    val title: String,
    val artists: List<String>,
    val durationMs: Long? = null,
    val available: Boolean = true,
    val exactSong: Song? = null
) {
    val artist: String get() = artists.joinToString(", ")
}

internal data class ImportedPlaylist(
    val service: ImportService,
    val title: String,
    val tracks: List<ImportedTrack>,
    val total: Int = tracks.size,
    val limited: Boolean = total > tracks.size
)

internal interface PlaylistSources {
    suspend fun resolve(link: String): ImportedPlaylist
}

internal enum class MatchStatus { Matched, Review, Missing }

internal data class PlaylistMatch(
    val track: ImportedTrack,
    val status: MatchStatus,
    val candidates: List<Song>,
    val reason: String? = null
)

internal class PlaylistImportException(message: String) : Exception(message)

private val sharedPlaylistLink = Regex("""https?://[^\s<>"']+|spotify:playlist:[A-Za-z0-9]{22}\b""", RegexOption.IGNORE_CASE)

internal fun sharedPlaylistLinks(text: String): Sequence<String> =
    sharedPlaylistLink.findAll(text.take(16_384)).map { it.value.trimEnd('.', ',', ')', ']', '}') }

internal suspend fun matchPlaylist(
    playlist: ImportedPlaylist,
    search: suspend (String) -> List<CatalogEntry>,
    onProgress: (Int) -> Unit
): List<PlaylistMatch> = coroutineScope {
    val results = arrayOfNulls<PlaylistMatch>(playlist.tracks.size)
    val cached = mutableMapOf<String, Deferred<List<CatalogEntry>?>>()
    val lock = Mutex()
    var cursor = 0
    var done = 0
    val searches = this
    List(minOf(3, results.size)) {
        async {
            while (true) {
                val index = lock.withLock { cursor++ }
                val track = playlist.tracks.getOrNull(index) ?: break
                results[index] = if (track.exactSong != null) {
                    PlaylistMatch(track, MatchStatus.Matched, listOf(track.exactSong))
                } else {
                    val query = listOf(track.title.matchKey().ifBlank { track.title }, track.artists.firstOrNull()
                        ?.substringBefore(',').orEmpty()).joinToString(" ").trim().take(120)
                    val pending = lock.withLock {
                        cached.getOrPut(query) {
                            searches.async {
                                try {
                                    search(query)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        }
                    }
                    val items = pending.await()
                    if (items == null) {
                        PlaylistMatch(track, MatchStatus.Missing, emptyList(), "Catalog search failed for this track.")
                    } else scoreMatches(track, items)
                }
                lock.withLock {
                    done++
                    if (done % 5 == 0 || done == results.size) onProgress(done)
                }
            }
        }
    }.awaitAll()
    results.map(::requireNotNull)
}

private data class ScoredTrack(val song: Song, val score: Double, val automatic: Boolean)

internal fun scoreMatches(track: ImportedTrack, items: List<CatalogEntry>): PlaylistMatch {
    val title = track.title.matchKey()
    val versions = versionTags(track.title)
    val artists = track.artists.flatMap { it.split(", ") }.map { it.matchKey().removePrefix("the ") }.filter(String::isNotBlank)
    val candidates = items.asSequence().filter { it.kind == CatalogKind.Song && catalogSongId.matches(it.id) }
        .distinctBy(CatalogEntry::id).map { entry ->
            val titleScore = similarity(title, entry.title.matchKey())
            val credits = entry.trackMetadata.artists.map(CatalogLink::title).ifEmpty { entry.subtitle.split(", ") }
            val artistScore = artists.take(2).maxOfOrNull { artist ->
                credits.maxOfOrNull { credit ->
                    val target = credit.matchKey().removePrefix("the ")
                    when {
                        target.isEmpty() -> 0.0
                        target == artist -> 1.0
                        " $target " in " $artist " || " $artist " in " $target " -> 0.8
                        similarity(artist, target) > 0.6 -> 0.5
                        else -> 0.0
                    }
                } ?: 0.0
            } ?: 0.0
            val delta = track.durationMs?.let { source -> entry.trackMetadata.durationMs?.let { abs(source - it) } }
            val duration = when {
                delta == null -> 0.6
                delta <= 2_000 -> 1.0
                delta <= 5_000 -> 0.8
                delta <= 10_000 -> 0.5
                delta <= 20_000 -> 0.2
                else -> 0.0
            }
            val sameVersion = versions == versionTags(entry.title)
            val score = 0.5 * titleScore + 0.3 * artistScore + 0.2 * duration - if (sameVersion) 0.0 else 0.2
            ScoredTrack(
                entry.song(), score,
                track.available && score >= 0.90 && titleScore >= 0.92 && artistScore >= 0.8 &&
                    sameVersion && delta != null && delta <= 4_000 && !videoTitle.containsMatchIn(entry.title)
            )
        }.sortedByDescending(ScoredTrack::score).take(3).filter { it.score >= 0.50 }.toList()
    val first = candidates.firstOrNull()
        ?: return PlaylistMatch(track, MatchStatus.Missing, emptyList(), "No close match on YouTube Music.")
    val status = if (first.automatic) MatchStatus.Matched else MatchStatus.Review
    val reason = when {
        !track.available -> "The original service marked this track unavailable."
        status == MatchStatus.Review -> "Check the artist, duration and recording version."
        else -> null
    }
    return PlaylistMatch(track, status, candidates.map(ScoredTrack::song), reason)
}

private val versionMarker = Regex(
    """\b(live|remix|mix|acoustic|instrumental|karaoke|demo|sped up|slowed|reverb|extended|radio edit|drumless|edit|cover)\b""",
    RegexOption.IGNORE_CASE
)
private val videoTitle = Regex("""\b(official video|lyric video|visuali[sz]er)\b""", RegexOption.IGNORE_CASE)
private val accents = Regex("""\p{M}+""")
private val editionNoise = Regex("""\b(remaster(?:ed)?|deluxe|edition|explicit|bonus track|(?:19|20)\d{2})\b""")
private val featured = Regex("""(?:\(|\[)\s*(feat|ft|featuring)\b[^)\]]*(?:\)|\])|\s+(feat|ft|featuring)\b.*$""")
private val punctuation = Regex("""[^\p{L}\p{N}]+""")

private fun versionTags(title: String) = versionMarker.findAll(title).map { it.value.lowercase() }.toSet()

private fun String.matchKey(): String = Normalizer.normalize(lowercase(), Normalizer.Form.NFKD)
    .replace(accents, "").replace(featured, " ").replace(videoTitle, " ").replace(editionNoise, " ")
    .replace("&", " and ").replace(punctuation, " ").trim()

private fun similarity(first: String, second: String): Double {
    if (first.isEmpty() || second.isEmpty()) return 0.0
    if (first == second) return 1.0
    val a = first.split(' ').toSet()
    val b = second.split(' ').toSet()
    val words = a.intersect(b).size.toDouble() / a.union(b).size
    val left = first.windowed(2).toSet()
    val right = second.windowed(2).toSet()
    val letters = if (left.isEmpty() || right.isEmpty()) 0.0
    else 2.0 * left.intersect(right).size / (left.size + right.size)
    return 0.45 * words + 0.55 * letters
}
