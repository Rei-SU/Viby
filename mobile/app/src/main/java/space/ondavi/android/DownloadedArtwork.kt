package space.ondavi.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal class DownloadedArtwork(private val directory: File) {
    private var wanted: Set<String>? = null

    @Synchronized
    fun retain(uris: Set<Uri>) {
        val next = uris.mapTo(mutableSetOf(), ::name)
        val previous = wanted ?: directory.list().orEmpty().map {
            it.removeSuffix(".new").removeSuffix(".bak")
        }.filter { it.endsWith(".jpg") }.toSet()
        wanted = next
        for (key in previous - next) {
            AtomicFile(File(directory, key)).delete()
        }
    }

    @Synchronized
    fun contains(uri: Uri): Boolean = File(directory, name(uri)).isFile

    @Synchronized
    fun read(uri: Uri): Bitmap? {
        val file = AtomicFile(File(directory, name(uri)))
        if (!file.baseFile.isFile) return null
        return try {
            val decoded = file.openRead().use { BitmapFactory.decodeStream(it) }
            if (decoded == null) file.delete()
            decoded
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun save(uri: Uri, bitmap: Bitmap) {
        val key = name(uri)
        if (wanted?.contains(key) != true) return
        val file = AtomicFile(File(directory, key))
        if (file.baseFile.isFile) return
        val stream = file.startWrite()
        try {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)) {
                throw IOException("Could not encode downloaded artwork")
            }
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun name(uri: Uri): String =
        MessageDigest.getInstance("SHA-256").digest(uri.toString().encodeToByteArray()).toHexString() + ".jpg"
}
