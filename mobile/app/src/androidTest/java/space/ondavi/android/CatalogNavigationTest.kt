package space.ondavi.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogNavigationTest {
    private val target = Song(
        "aaaaaaaaaaa", "Track (Official Video)", "Beyoncé",
        metadata = TrackMetadata(durationMs = 200_000)
    )
    private val audio = Song("bbbbbbbbbbb", "Track (feat. Guest)", "Beyonce", metadata = TrackMetadata(durationMs = 203_000))

    @Test
    fun matchesReleaseRowByRecordingAndRejectsOtherArtistsOrVersions() {
        val wrongArtist = audio.copy(artist = "Different Artist")
        val wrongVersion = audio.copy(title = "Track (Live)")
        val wrongDuration = audio.copy(metadata = TrackMetadata(durationMs = 225_000))
        assertEquals(audio, findReleaseTrack(listOf(wrongArtist, wrongVersion, wrongDuration, audio), target))
        assertNull(findReleaseTrack(listOf(wrongArtist, wrongVersion, wrongDuration), target))
        assertNull(findReleaseTrack(listOf(audio, audio.copy(id = "ccccccccccc")), target))
        assertEquals(target, findReleaseTrack(listOf(audio, target), target))
    }

    @Test
    fun audioReuseRequiresAnOfficialVideoAndCloselyMatchingDuration() {
        val video = target.copy(metadata = target.metadata.copy(recordingKind = RecordingKind.MusicVideo))
        val official = audio.copy(metadata = audio.metadata.copy(recordingKind = RecordingKind.Audio))
        assertTrue(isVerifiedRecordingAlias(video, official))
        assertFalse(isVerifiedRecordingAlias(video, official.copy(artist = "Wrong artist")))
        assertFalse(isVerifiedRecordingAlias(video, official.copy(metadata = official.metadata.copy(durationMs = 205_000))))
        assertFalse(isVerifiedRecordingAlias(video.copy(metadata = video.metadata.copy(recordingKind = RecordingKind.Upload)), official))
        assertEquals(listOf(official.id), recordingAlternatives(video.id, mapOf(video.id to official.id)))
        assertEquals(listOf(video.id), recordingAlternatives(official.id, mapOf(video.id to official.id)))
    }

    @Test
    fun preservesNameOnlyFeaturedCreditsAcrossStorage() {
        val main = JSONObject().put("text", "Main artist").put("navigationEndpoint",
            JSONObject().put("browseEndpoint", JSONObject().put("browseId", "UC123456789")))
        val runs = listOf(JSONObject().put("text", "Song"), JSONObject().put("text", " • "), main,
            JSONObject().put("text", ", "), JSONObject().put("text", "Featured artist"),
            JSONObject().put("text", " • "), JSONObject().put("text", "Album name"),
            JSONObject().put("text", "2021"))
        val credits = artistLinks(runs)
        assertEquals(listOf(CatalogLink("UC123456789", "Main artist"), CatalogLink("", "Featured artist")), credits)
        val metadata = TrackMetadata(artists = credits)
        assertEquals(metadata, metadata.json().trackMetadata())
    }
}
