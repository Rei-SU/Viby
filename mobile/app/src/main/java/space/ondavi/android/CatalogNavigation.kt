package space.ondavi.android

import kotlinx.coroutines.CancellationException
import java.text.Normalizer
import kotlin.math.abs

private val marks = Regex("\\p{M}+")
private val nonName = Regex("[^\\p{L}\\p{N}]+")
private val primaryCredit = Regex(",\\s+|\\s+(?:feat(?:uring)?|ft)\\.?\\s+", RegexOption.IGNORE_CASE)
private val trailingCredit = Regex("\\s+(?:feat|ft|featuring)\\.?\\s+.+$")
private val titleAnnotation = Regex("""[\[(]\s*(?:(?:feat|ft|featuring)\.?\s[^\])]*|(?:official\s+)?(?:music\s+)?(?:video|audio|visuali[sz]er|lyric\s+video|hd|4k)\s*)[\])]""")
private val videoLabel = Regex("\\s*(?:official|lyric)\\s+video\\s*")
private val spaces = Regex("\\s+")
private val releaseQualifier = Regex("""[\[(][^\])]*[\])]""")
private const val DURATION_TOLERANCE_MS = 8_000L

internal fun artistIdentity(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFKD).replace(marks, "").lowercase()
        .replace(nonName, " ").trim()

private fun Song.artistIdentity(): String =
    artistIdentity(metadata.artists.firstOrNull()?.title ?: artist.split(primaryCredit, limit = 2).first())

private fun titleIdentity(title: String): String =
    title.lowercase().replace(titleAnnotation, " ").replace(trailingCredit, " ")
        .replace(videoLabel, " ").replace(spaces, " ").trim()

internal fun findReleaseTrack(songs: List<Song>, target: Song): Song? {
    songs.firstOrNull { it.id == target.id }?.let { return it }
    val title = titleIdentity(target.title)
    val artist = target.artistIdentity()
    if (title.isEmpty() || artist.isEmpty()) return null
    val matches = songs.filter { titleIdentity(it.title) == title && it.artistIdentity() == artist }
    val duration = target.metadata.durationMs ?: return matches.singleOrNull()
    val timed = matches.mapNotNull { song ->
        song.metadata.durationMs?.let { length -> song to abs(length - duration) }
    }.filter { it.second <= DURATION_TOLERANCE_MS }.sortedBy { it.second }
    if (timed.isEmpty()) return matches.singleOrNull()?.takeIf { it.metadata.durationMs == null }
    if (timed.getOrNull(1)?.second == timed.first().second) return null
    return timed.first().first
}

internal fun isVerifiedRecordingAlias(video: Song, audio: Song): Boolean {
    if (video.id == audio.id || !catalogSongId.matches(video.id) || !catalogSongId.matches(audio.id) ||
        video.metadata.recordingKind != RecordingKind.MusicVideo || audio.metadata.recordingKind != RecordingKind.Audio
    ) return false
    val videoLength = video.metadata.durationMs ?: return false
    val audioLength = audio.metadata.durationMs ?: return false
    val videoAlbum = video.metadata.album?.id?.takeIf(String::isNotBlank)
    val audioAlbum = audio.metadata.album?.id?.takeIf(String::isNotBlank)
    if (videoAlbum != null && audioAlbum != null && videoAlbum != audioAlbum) return false
    return abs(videoLength - audioLength) <= 3_000L && findReleaseTrack(listOf(audio), video) != null
}

internal data class FocusedRelease(val page: CatalogPage, val songId: String)

internal suspend fun MusicSource.findTrackRelease(song: Song): FocusedRelease? {
    suspend fun release(entry: CatalogEntry): FocusedRelease? {
        val page = try {
            browse(entry)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
        if (page.songs.size < 2 || page.entry.subtitle.split('·', '•').any { it.trim().equals("single", true) }) {
            return null
        }
        val match = findReleaseTrack(page.songs, song) ?: return null
        return FocusedRelease(page, match.id)
    }

    val tagged = song.metadata.album?.takeIf { it.id.isNotBlank() }?.entry(CatalogKind.Album)
    if (tagged != null) release(tagged)?.let { return it }
    if (song.artistIdentity().isEmpty()) return null
    val title = song.title.replace(releaseQualifier, " ").replace(spaces, " ").trim().ifBlank { song.title }
    val artist = song.metadata.artists.firstOrNull()?.title ?: song.artist.split(primaryCredit, limit = 2).first()
    val candidates = search("$title $artist", CatalogKind.Album)
    for (entry in candidates.filterNot { it.id == tagged?.id }.take(4)) {
        release(entry)?.let { return it }
    }
    return null
}
