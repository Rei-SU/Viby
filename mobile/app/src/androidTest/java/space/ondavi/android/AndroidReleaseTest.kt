package space.ondavi.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class AndroidReleaseTest {
    @Test
    fun releaseSelectionUsesStableAndroidTagsAndMonotonicVersionCodes() {
        val installed = version("0.9.9").code
        val feed = JSONArray()
            .put(release("v99.0.0"))
            .put(release("android-v0.9.10"))
            .put(release("android-v1.0.0"))
            .put(release("android-v1.1.0").put("prerelease", true))
            .put(release("android-v1.2.0").put("draft", true))
            .put(release("android-v1.3.0").put("assets", JSONArray()))
            .put(release("android-v1.4.0-rc.1"))
        val available = findAndroidRelease(feed, installed)!!
        assertEquals(version("1.0.0"), available.version)
        assertEquals(1_000_001L, available.version.code)
        assertEquals(checksum, available.sha256)
        assertNull(available.checksumFile)
        assertNull(findAndroidRelease(feed, available.version.code))
        assertNull(AndroidReleaseVersion.parse("0.1000.0"))
    }

    @Test
    fun releaseUsesSidecarIfGitHubDoesNotSupplyADigest() {
        val revision = release("android-v1.0.0")
        val assets = revision.getJSONArray("assets")
        assets.getJSONObject(0).remove("digest")
        assets.put(asset("android-v1.0.0", "$ANDROID_RELEASE_ASSET.sha256"))
        val available = findAndroidRelease(JSONArray().put(revision), 0)!!
        assertNull(available.sha256)
        assertEquals("https://github.com/$ANDROID_RELEASE_REPOSITORY/releases/download/android-v1.0.0/$ANDROID_RELEASE_ASSET.sha256",
            available.checksumFile)
        assertEquals(checksum, androidApkChecksum("$checksum *$ANDROID_RELEASE_ASSET\r\n"))
        assertIOException { androidApkChecksum("$checksum different.apk") }
    }

    @Test
    fun releaseRejectsMissingChecksumAndUnexpectedDownloadUrl() {
        val noChecksum = release("android-v1.0.0")
        noChecksum.getJSONArray("assets").getJSONObject(0).remove("digest")
        assertIOException { findAndroidRelease(JSONArray().put(noChecksum), 0) }

        val malicious = release("android-v1.0.0")
        val apk = malicious.getJSONArray("assets").getJSONObject(0)
        apk.put("digest", "unrecognized:sha256:$checksum")
        assertIOException { findAndroidRelease(JSONArray().put(malicious), 0) }
        apk.put("digest", "sha256:$checksum")
        apk.put("browser_download_url", "https://example.invalid/$ANDROID_RELEASE_ASSET")
        assertIOException { findAndroidRelease(JSONArray().put(malicious), 0) }
    }

    @Test
    fun apkStreamRequiresExactByteCountAndChecksum() {
        val received = ByteArrayOutputStream()
        val payload = "abc".toByteArray()
        verifyAndCopyAndroidApk(payload.inputStream(), received, 3, checksum)
        assertArrayEquals(payload, received.toByteArray())
        assertIOException { verifyAndCopyAndroidApk(payload.inputStream(), ByteArrayOutputStream(), 2, checksum) }
        assertIOException { verifyAndCopyAndroidApk(payload.inputStream(), ByteArrayOutputStream(), 4, checksum) }
        assertIOException { verifyAndCopyAndroidApk("xyz".byteInputStream(), ByteArrayOutputStream(), 3, checksum) }
    }

    @Test
    fun notesPreserveUnseenVersionsAndIgnoreFreshInstallFutureOrDuplicateEntries() {
        val entries = parseAndroidReleaseNotes(
            """{"entries":[
                {"version":"1.1.0","sections":[{"title":"Added","items":["Future"]}]},
                {"version":"0.9.1","sections":[{"title":"Fixed","items":["Older"]}]},
                {"version":"1.0.0","sections":[{"title":"Added","items":["Current","",null,17]}]},
                {"version":"1.0.0","sections":[{"title":"Fixed","items":["Duplicate"]}]},
                {"version":"0.9.0","sections":[{"title":"Fixed","items":["Already seen"]}]},
                {"version":"0.8.0","sections":[{"title":"Added","items":[null]}]}
            ]}"""
        )
        val current = version("1.0.0").code
        val seen = version("0.9.0").code
        assertEquals(listOf("1.1.0", "1.0.0", "0.9.1", "0.9.0"), entries.map { it.version.name })
        assertEquals(listOf("Current"), entries[1].sections.single().items)
        assertEquals(emptyList<AndroidReleaseNotes>(), unseenAndroidReleaseNotes(entries, current, 0, false))
        assertEquals(listOf("1.0.0"), unseenAndroidReleaseNotes(entries, current, 0, true).map { it.version.name })
        assertEquals(listOf("1.0.0", "0.9.1"), unseenAndroidReleaseNotes(entries, current, seen, true).map { it.version.name })
        assertEquals(emptyList<AndroidReleaseNotes>(), unseenAndroidReleaseNotes(entries, current, current, true))
    }

    private fun version(name: String) = requireNotNull(AndroidReleaseVersion.parse(name))

    private fun release(tag: String) = JSONObject()
        .put("tag_name", tag)
        .put("assets", JSONArray().put(asset(tag, ANDROID_RELEASE_ASSET)))

    private fun asset(tag: String, name: String) = JSONObject()
        .put("name", name)
        .put("size", 3)
        .put("digest", "sha256:$checksum")
        .put("browser_download_url", "https://github.com/$ANDROID_RELEASE_REPOSITORY/releases/download/$tag/$name")

    private fun assertIOException(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            return
        }
        throw AssertionError("Expected IOException")
    }

    private val checksum = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
}
