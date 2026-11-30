package space.ondavi.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal const val ANDROID_RELEASE_REPOSITORY = "Rei-SU/Ondavi"
internal const val ANDROID_RELEASE_TAG_PREFIX = "android-v"
internal const val ANDROID_RELEASE_ASSET = "Ondavi-android.apk"
internal const val MAX_ANDROID_APK_BYTES = 256L * 1024 * 1024

@ConsistentCopyVisibility
internal data class AndroidReleaseVersion private constructor(val name: String, val code: Long) {
    companion object {
        private val format = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)")

        fun parse(name: String): AndroidReleaseVersion? {
            val parts = format.matchEntire(name)?.groupValues ?: return null
            val major = parts[1].toLongOrNull()?.takeIf { it <= 2099 } ?: return null
            val minor = parts[2].toLongOrNull()?.takeIf { it <= 999 } ?: return null
            val patch = parts[3].toLongOrNull()?.takeIf { it <= 999 } ?: return null
            return AndroidReleaseVersion(name, major * 1_000_000 + minor * 1_000 + patch + 1)
        }
    }
}

internal data class AndroidRelease(
    val version: AndroidReleaseVersion,
    val page: String,
    val apk: String,
    val bytes: Long,
    val sha256: String?,
    val checksumFile: String?
)

private val sha256Hex = Regex("[0-9a-fA-F]{64}")

/**
 * Desktop and Android have separate tag streams. Compare only published Android
 * releases that carry the APK, regardless of GitHub's latest or list ordering.
 */
internal fun findAndroidRelease(releases: JSONArray, installedCode: Long): AndroidRelease? {
    val best = releases.objects()
        .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
        .mapNotNull { release ->
            val tag = release.optString("tag_name")
            if (!tag.startsWith(ANDROID_RELEASE_TAG_PREFIX)) return@mapNotNull null
            val version = AndroidReleaseVersion.parse(tag.removePrefix(ANDROID_RELEASE_TAG_PREFIX))
                ?.takeIf { it.code > installedCode } ?: return@mapNotNull null
            val assets = release.optJSONArray("assets")?.objects().orEmpty()
            val apk = assets.firstOrNull { it.optString("name") == ANDROID_RELEASE_ASSET }
                ?: return@mapNotNull null
            ReleaseAsset(tag, version, apk, assets.firstOrNull { it.optString("name") == "$ANDROID_RELEASE_ASSET.sha256" })
        }.maxByOrNull { it.version.code } ?: return null

    val asset = best.apk
    val apk = releaseAssetUrl(best.tag, ANDROID_RELEASE_ASSET, asset)
    val bytes = asset.optLong("size", -1).takeIf { it in 1..MAX_ANDROID_APK_BYTES }
        ?: throw IOException("The Android release has an invalid APK size.")
    val digest = asset.opt("digest")?.takeUnless { it == JSONObject.NULL }
    val checksum = if (digest == null) null else {
        (digest as? String)?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            ?.takeIf(sha256Hex::matches)?.lowercase()
            ?: throw IOException("The Android release has an invalid APK checksum.")
    }
    val checksumFile = if (checksum == null) {
        best.checksumFile?.let { releaseAssetUrl(best.tag, "$ANDROID_RELEASE_ASSET.sha256", it) }
            ?: throw IOException("The Android release has no APK checksum.")
    } else null
    return AndroidRelease(
        best.version, "https://github.com/$ANDROID_RELEASE_REPOSITORY/releases/tag/${best.tag}",
        apk, bytes, checksum, checksumFile
    )
}

internal fun androidApkChecksum(body: String): String {
    val fields = body.trim().split(Regex("\\s+"))
    if (fields.size !in 1..2 || !sha256Hex.matches(fields[0]) ||
        (fields.size == 2 && fields[1].removePrefix("*") != ANDROID_RELEASE_ASSET)
    ) throw IOException("The Android release has an invalid APK checksum file.")
    return fields[0].lowercase()
}

private fun releaseAssetUrl(tag: String, name: String, asset: JSONObject): String {
    val expected = "https://github.com/$ANDROID_RELEASE_REPOSITORY/releases/download/$tag/$name"
    if (asset.optString("browser_download_url") != expected) {
        throw IOException("The Android release has an unexpected download URL.")
    }
    return expected
}

private data class ReleaseAsset(
    val tag: String,
    val version: AndroidReleaseVersion,
    val apk: JSONObject,
    val checksumFile: JSONObject?
)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
