package space.ondavi.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val UPDATE_CACHE = "android-updates"
private const val APK_MIME = "application/vnd.android.package-archive"
private const val RELEASE_PAGE_SIZE = 100
private const val MAX_RELEASE_PAGES = 20
private const val MAX_RELEASE_RESPONSE = 16L * 1024 * 1024
private const val MAX_CHECKSUM_RESPONSE = 1024L

internal class AndroidUpdateClient(context: Context) {
    private val app = context.applicationContext
    private val updateCache = File(app.cacheDir, UPDATE_CACHE)

    suspend fun findUpdate(): AndroidRelease? = withContext(Dispatchers.IO) {
        val installedCode = PackageInfoCompat.getLongVersionCode(installedPackage())
        val releases = JSONArray()
        for (page in 1..MAX_RELEASE_PAGES) {
            currentCoroutineContext().ensureActive()
            val url = URL("https://api.github.com/repos/$ANDROID_RELEASE_REPOSITORY/releases?per_page=$RELEASE_PAGE_SIZE&page=$page")
            val entries = JSONArray(readResponse(url, MAX_RELEASE_RESPONSE))
            for (index in 0 until entries.length()) releases.put(entries.get(index))
            if (entries.length() < RELEASE_PAGE_SIZE) {
                return@withContext findAndroidRelease(releases, installedCode)
            }
        }
        throw IOException("The Android release list exceeds the supported size.")
    }

    suspend fun download(release: AndroidRelease): VerifiedApk {
        var temporary: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val sha256 = release.sha256 ?: androidApkChecksum(
                    readResponse(URL(requireNotNull(release.checksumFile)), MAX_CHECKSUM_RESPONSE)
                )
                if (!updateCache.isDirectory && !updateCache.mkdirs() && !updateCache.isDirectory) {
                    throw IOException("The Android update folder could not be created.")
                }
                // A week allows a paused updater and the package installer to finish reading.
                val expiry = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
                updateCache.listFiles()?.filter {
                    it.name.startsWith("ondavi-update-") && it.name.endsWith(".apk") && it.lastModified() < expiry
                }?.forEach { it.delete() }
                val apk = File.createTempFile("ondavi-update-", ".apk", updateCache)
                temporary = apk
                val coroutine = currentCoroutineContext()
                withResponse(URL(release.apk)) { input, returnedBytes ->
                    if (returnedBytes >= 0 && returnedBytes != release.bytes) {
                        throw IOException("The Android APK download size does not match the release.")
                    }
                    apk.outputStream().use { output ->
                        verifyAndCopyAndroidApk(input, output, release.bytes, sha256) { coroutine.ensureActive() }
                    }
                }
                verifyPackage(apk, release.version)
                VerifiedApk(release, apk)
            }.also { temporary = null }
        } finally {
            temporary?.delete()
        }
    }

    fun canInstallUpdates(): Boolean = app.packageManager.canRequestPackageInstalls()

    fun allowUpdatesIntent() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))

    fun installIntent(apk: VerifiedApk): Intent {
        val file = apk.file
        if (file.parentFile != updateCache || !file.isFile || file.length() != apk.release.bytes) {
            throw IOException("The verified Android APK is no longer available. Download it again.")
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    class VerifiedApk internal constructor(val release: AndroidRelease, internal val file: File)

    @Suppress("DEPRECATION")
    private fun installedPackage(flags: Int = 0): PackageInfo =
        app.packageManager.getPackageInfo(app.packageName, flags)

    @Suppress("DEPRECATION")
    private fun verifyPackage(file: File, version: AndroidReleaseVersion) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = installedPackage(flags)
        val downloaded = app.packageManager.getPackageArchiveInfo(file.path, flags)
            ?: throw IOException("The downloaded file is not a valid Android APK.")
        val code = PackageInfoCompat.getLongVersionCode(downloaded)
        if (downloaded.packageName != installed.packageName || code != version.code ||
            downloaded.versionName != version.name || code <= PackageInfoCompat.getLongVersionCode(installed)
        ) throw IOException("The downloaded APK does not match this app and release version.")
        val certificates = packageCertificates(installed)
        if (certificates.isEmpty() || certificates != packageCertificates(downloaded)) {
            throw IOException("The downloaded APK was signed with a different certificate.")
        }
    }

    @Suppress("DEPRECATION")
    private fun packageCertificates(info: PackageInfo) = (
        if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
    ).orEmpty().toSet()
}

internal fun verifyAndCopyAndroidApk(
    input: InputStream,
    output: OutputStream,
    expectedBytes: Long,
    expectedSha256: String,
    checkCancellation: () -> Unit = {}
) {
    val digest = MessageDigest.getInstance("SHA-256")
    copyLimited(input, output, expectedBytes, digest, checkCancellation).also { bytes ->
        if (bytes != expectedBytes) throw IOException("The downloaded APK is incomplete.")
    }
    val checksum = digest.digest().joinToString("") { "%02x".format(it) }
    if (checksum != expectedSha256) throw IOException("The downloaded APK failed its checksum verification.")
}

private fun readResponse(url: URL, maxBytes: Long): String = withResponse(url) { input, size ->
    if (size > maxBytes) throw IOException("The Android release response exceeds the supported size.")
    val output = ByteArrayOutputStream()
    copyLimited(input, output, maxBytes)
    output.toString(Charsets.UTF_8.name())
}

private fun copyLimited(
    input: InputStream,
    output: OutputStream,
    limit: Long,
    digest: MessageDigest? = null,
    checkCancellation: () -> Unit = {}
): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var bytes = 0L
    while (true) {
        checkCancellation()
        val count = input.read(buffer)
        if (count < 0) return bytes
        bytes += count
        if (bytes > limit) throw IOException("The Android update response exceeded the expected size.")
        digest?.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
}

private val assetHosts = setOf(
    "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
    "github-releases.githubusercontent.com"
)

private fun <T> withResponse(original: URL, read: (InputStream, Long) -> T): T {
    val metadata = original.host == "api.github.com"
    val allowedHosts = if (metadata) setOf("api.github.com") else assetHosts
    var url = original
    repeat(6) {
        if (url.protocol != "https" || url.host !in allowedHosts || url.userInfo != null ||
            url.port !in listOf(-1, 443) || url.ref != null
        ) throw IOException("The Android release redirected to an unexpected server.")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "Ondavi-Android-Updater")
            if (metadata) {
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10")
            }
            when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> return connection.inputStream.use {
                    read(it, connection.contentLengthLong)
                }
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("The Android release redirect has no destination.")
                    url = URL(url, location)
                }
                else -> throw IOException("GitHub returned HTTP $status while reading the Android release.")
            }
        } finally {
            connection.disconnect()
        }
    }
    throw IOException("The Android release redirected too many times.")
}
