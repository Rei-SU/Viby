package space.ondavi.android

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class RecordingAliases(private val preferences: SharedPreferences) {
    private val records = MutableStateFlow(preferences.all.mapNotNull { (id, value) ->
        (value as? String)?.takeIf { catalogSongId.matches(id) && catalogSongId.matches(it) && id != it }
            ?.let { id to it }
    }.toMap())
    val state = records.asStateFlow()

    @Synchronized
    fun remember(video: Song, audio: Song) {
        if (!isVerifiedRecordingAlias(video, audio)) return
        val existing = records.value
        if (video.id in existing || audio.id in existing || video.id in existing.values) return
        preferences.edit { putString(video.id, audio.id) }
        records.value = existing + (video.id to audio.id)
    }

    fun rememberSearchResults(entries: List<CatalogEntry>) {
        val songs = entries.filter { it.kind == CatalogKind.Song }.map(CatalogEntry::song)
        val audio = songs.filter { it.metadata.recordingKind == RecordingKind.Audio }
        for (video in songs.filter { it.metadata.recordingKind == RecordingKind.MusicVideo }) {
            findReleaseTrack(audio, video)?.let { remember(video, it) }
        }
    }

    fun alternatives(uri: Uri): List<Uri> {
        if (!isSongUri(uri)) return emptyList()
        return recordingAlternatives(uri.lastPathSegment.orEmpty(), records.value).map { songUri(it, songQuality(uri)) }
    }

    companion object {
        @Volatile private var instance: RecordingAliases? = null

        fun get(context: Context): RecordingAliases = instance ?: synchronized(this) {
            instance ?: RecordingAliases(
                context.applicationContext.getSharedPreferences("recording_aliases", Context.MODE_PRIVATE)
            ).also { instance = it }
        }
    }
}

internal fun recordingAlternatives(id: String, aliases: Map<String, String>): List<String> {
    val audio = aliases[id] ?: id
    return buildList {
        if (audio != id) add(audio)
        for ((video, target) in aliases) if (target == audio && video != id) add(video)
    }
}
