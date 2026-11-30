package space.ondavi.android

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.abs

internal data class LyricLine(val positionMs: Long, val text: String)

internal sealed interface Lyrics {
    data class Synced(val lines: List<LyricLine>) : Lyrics
    data class Plain(val text: String, val source: String) : Lyrics
    data object Instrumental : Lyrics
    data object Missing : Lyrics
    data object Offline : Lyrics
}

internal class LyricsRepository private constructor(private val application: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = mutableMapOf<String, Deferred<Lyrics>>()
    private val queued = mutableSetOf<String>()
    private val pending = Channel<Song>(Channel.UNLIMITED)
    private val directory = File(application.noBackupFilesDir, "lyrics")
    private val network = NetworkMode.get(application)

    init {
        repeat(2) {
            scope.launch {
                for (song in pending) {
                    try {
                        if (online()) load(song)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A network failure leaves this track eligible for a future fetch.
                    } finally {
                        synchronized(queued) { queued.remove(song.id) }
                    }
                }
            }
        }
    }

    fun prefetch(song: Song) {
        if (!catalogSongId.matches(song.id) || !online()) return
        synchronized(queued) {
            if (queued.add(song.id) && pending.trySend(song).isFailure) queued.remove(song.id)
        }
    }

    suspend fun load(song: Song, durationMs: Long? = song.metadata.durationMs): Lyrics {
        if (song.isLocal && song.artist.isBlank()) return Lyrics.Missing
        val work = synchronized(inFlight) {
            inFlight[song.id] ?: scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val cache = cacheFile(song.id)
                read(cache)?.let { return@async it }
                if (!online()) return@async Lyrics.Offline
                val found = lookup(song, durationMs)
                if (!online() && found == Lyrics.Missing) return@async Lyrics.Offline
                runCatching { save(cache, found) }
                found
            }.also { created ->
                inFlight[song.id] = created
                created.invokeOnCompletion { synchronized(inFlight) { inFlight.remove(song.id, created) } }
            }
        }
        return work.await()
    }

    private fun online(): Boolean = !network.state.value.offline

    private fun cacheFile(id: String): AtomicFile {
        val key = if (catalogSongId.matches(id)) id else MessageDigest.getInstance("SHA-256")
            .digest(id.encodeToByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(directory, "$key.json"))
    }

    private fun read(file: AtomicFile): Lyrics? = runCatching {
        val record = JSONObject(file.readFully().decodeToString())
        when (record.optString("kind")) {
            "synced" -> {
                val lines = record.getJSONArray("lines")
                Lyrics.Synced((0 until lines.length()).map { index ->
                    val line = lines.getJSONArray(index)
                    LyricLine(line.getLong(0), line.getString(1))
                })
            }
            "plain" -> Lyrics.Plain(record.getString("text"), record.getString("source"))
            "instrumental" -> Lyrics.Instrumental
            "missing" -> Lyrics.Missing.takeIf {
                System.currentTimeMillis() - record.optLong("checkedAt") < MISS_TTL
            }
            else -> null
        }
    }.getOrNull()

    private fun save(file: AtomicFile, lyrics: Lyrics) {
        val json = when (lyrics) {
            is Lyrics.Synced -> JSONObject().put("kind", "synced").put(
                "lines", JSONArray(lyrics.lines.map { JSONArray().put(it.positionMs).put(it.text) })
            )
            is Lyrics.Plain -> JSONObject().put("kind", "plain").put("text", lyrics.text).put("source", lyrics.source)
            Lyrics.Instrumental -> JSONObject().put("kind", "instrumental")
            Lyrics.Missing -> JSONObject().put("kind", "missing").put("checkedAt", System.currentTimeMillis())
            Lyrics.Offline -> return
        }
        directory.mkdirs()
        val output = file.startWrite()
        try {
            output.write(json.toString().encodeToByteArray())
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun lookup(song: Song, durationMs: Long?): Lyrics {
        val artist = song.metadata.artists.firstOrNull()?.title ?: primaryArtist(song.artist)
        val album = song.metadata.album?.title.orEmpty()
        val seconds = durationMs?.takeIf { it > 0 }?.let { (it + 500) / 1000 }
        var failed = false
        fun request(uri: Uri): Any? = try {
            fetch(uri)
        } catch (_: Exception) {
            failed = true
            null
        }
        fun lrclib(endpoint: String, title: String) = "https://lrclib.net/api/$endpoint".toUri().buildUpon()
            .appendQueryParameter("track_name", title)
            .apply { if (artist.isNotBlank()) appendQueryParameter("artist_name", artist) }

        val exact = lrclib("get", song.title).apply {
            if (album.isNotBlank()) appendQueryParameter("album_name", album)
            if (seconds != null) appendQueryParameter("duration", seconds.toString())
        }.build()
        (request(exact) as? JSONObject)?.lyrics()?.let { return it }

        val candidates = request(lrclib("search", cleanTitle(song.title)).build()) as? JSONArray
        val wantedTitle = compare(cleanTitle(song.title))
        val wantedArtist = compare(artist)
        val match = (0 until (candidates?.length() ?: 0)).mapNotNull { candidates?.optJSONObject(it) }.mapNotNull {
            if (compare(cleanTitle(it.optString("trackName"))) != wantedTitle) return@mapNotNull null
            val rawCredit = it.optString("artistName")
            val credited = compare(rawCredit)
            if (wantedArtist.isNotBlank() && credited != wantedArtist && credited != compare(song.artist) &&
                compare(primaryArtist(rawCredit)) != wantedArtist
            ) return@mapNotNull null
            val duration = it.optDouble("duration").takeIf { value -> value.isFinite() && value > 0 }
            val drift = if (seconds != null && duration != null) abs(duration - seconds) else 8.0
            if (drift > 20) return@mapNotNull null
            val entry = it.lyrics() ?: return@mapNotNull null
            val matchingAlbum = album.isNotBlank() && compare(it.optString("albumName")) == compare(album)
            (drift + if (entry is Lyrics.Synced) 0 else 4).let { score ->
                (score - if (matchingAlbum) 3 else 0) to entry
            }
        }.minByOrNull { it.first }?.second
        if (match != null) return match

        if (artist.isNotBlank()) {
            val fallback = "https://api.lyrics.ovh/v1".toUri().buildUpon()
                .appendPath(artist).appendPath(cleanTitle(song.title)).build()
            val plain = ((request(fallback) as? JSONObject)?.opt("lyrics") as? String).orEmpty().trim()
            if (plain.isNotBlank()) return Lyrics.Plain(plain, "lyrics.ovh")
        }
        if (failed) throw IOException("Lyrics couldn’t be loaded. Try again.")
        return Lyrics.Missing
    }

    private fun fetch(uri: Uri): Any? {
        if (!online()) return null
        val connection = URL(uri.toString()).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 7_000
            connection.setRequestProperty("User-Agent", "Ondavi Android (https://github.com/Rei-SU/Ondavi)")
            connection.setRequestProperty("Accept", "application/json")
            when (val status = connection.responseCode) {
                400, 404 -> null
                200 -> connection.inputStream.use { input ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (bytes.size() + count > 1_048_576) throw IOException("Lyrics response is too large.")
                        bytes.write(buffer, 0, count)
                    }
                    JSONTokener(bytes.toString(Charsets.UTF_8.name())).nextValue()
                }
                else -> throw IOException("Lyrics service returned HTTP $status.")
            }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val MISS_TTL = 24 * 60 * 60 * 1000L
        @Volatile private var instance: LyricsRepository? = null

        fun get(context: Context): LyricsRepository = instance ?: synchronized(this) {
            instance ?: LyricsRepository(context.applicationContext as Application).also { instance = it }
        }
    }
}

private fun JSONObject.lyrics(): Lyrics? {
    if (optBoolean("instrumental")) return Lyrics.Instrumental
    val lines = parseLrc((opt("syncedLyrics") as? String).orEmpty())
    if (lines.isNotEmpty()) return Lyrics.Synced(lines)
    val plain = (opt("plainLyrics") as? String).orEmpty().trim()
    return plain.takeIf(String::isNotBlank)?.let { Lyrics.Plain(it, "LRCLIB") }
}

private val timestamp = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
private val lrcOffset = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)
private val versionTitle = Regex("""\s*[\[(][^\])]*(?:feat\.?|ft\.?|with|remaster(?:ed)?|version|edit)[^\])]*[\])]""", RegexOption.IGNORE_CASE)
private val normalizedWords = Regex("[^\\p{L}\\p{N}]+")
private val featureCredit = Regex("\\s+(?:feat\\.?|ft\\.?|with)\\s+", RegexOption.IGNORE_CASE)

internal fun parseLrc(text: String): List<LyricLine> {
    val offset = lrcOffset.find(text)?.groupValues?.get(1)?.toLongOrNull()?.coerceIn(-60_000, 60_000) ?: 0L
    return text.lineSequence().flatMap { row ->
        val content = timestamp.replace(row, "").trim()
        if (content.isBlank()) emptySequence()
        else timestamp.findAll(row).map { stamp ->
            val (minutes, seconds, milliseconds) = stamp.destructured
            val time = minutes.toLong() * 60_000 + seconds.toLong() * 1000 + milliseconds.padEnd(3, '0').toLong()
            LyricLine((time + offset).coerceAtLeast(0), content)
        }
    }.sortedBy(LyricLine::positionMs).toList()
}

internal fun lyricIndexAt(lines: List<LyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (lines[middle].positionMs <= positionMs) low = middle + 1 else high = middle
    }
    return low - 1
}

private fun compare(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase().replace(normalizedWords, " ").trim()

private fun cleanTitle(title: String): String = versionTitle.replace(title, "").trim()

private fun primaryArtist(credit: String): String = credit.split(featureCredit, limit = 2).first().trim()
