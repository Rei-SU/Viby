package space.ondavi.android

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.EOFException
import java.io.IOException

@OptIn(UnstableApi::class)
internal class DownloadRangeSource(private val upstream: DataSource) : DataSource by upstream {
    private var request: DataSpec? = null
    private var position = 0L
    private var end = 0L
    private var segmentEnd = 0L
    private var resourceLength = 0L

    override fun open(dataSpec: DataSpec): Long {
        request = null
        if (!isSongUri(dataSpec.uri)) return upstream.open(dataSpec)
        position = dataSpec.position
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) CHUNK_BYTES
        else minOf(CHUNK_BYTES, dataSpec.length)
        val range = try {
            openRange(dataSpec, length)
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (error.responseCode != 416) throw error
            null
        }
        if (range == null) {
            upstream.close()
            return upstream.open(dataSpec)
        }
        resourceLength = range.total
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) resourceLength
        else position + minOf(dataSpec.length, resourceLength - position)
        segmentEnd = range.endExclusive
        request = dataSpec
        return end - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val spec = request ?: return upstream.read(buffer, offset, length)
        if (position == end) return C.RESULT_END_OF_INPUT
        if (position == segmentEnd) {
            upstream.close()
            val range = openRange(spec, minOf(CHUNK_BYTES, end - position))
            if (range == null || range.total != resourceLength) {
                throw IOException("The download response changed between byte ranges.")
            }
            segmentEnd = range.endExclusive
        }
        val count = upstream.read(buffer, offset, minOf(length.toLong(), segmentEnd - position).toInt())
        if (count == C.RESULT_END_OF_INPUT) throw EOFException("The download range ended early.")
        position += count
        return count
    }

    private fun openRange(spec: DataSpec, length: Long): ByteRange? {
        upstream.open(spec.buildUpon().setPosition(position).setLength(length).build())
        val header = upstream.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", true) }
            ?.value?.firstOrNull() ?: return null
        val match = CONTENT_RANGE.matchEntire(header) ?: return null
        val (start, last, total) = match.groupValues.drop(1).map { it.toLongOrNull() ?: return null }
        if (start != position || last < start || last >= total || last - start >= length) {
            throw IOException("The server returned an unexpected download range.")
        }
        return ByteRange(last + 1, total)
    }

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        request = null
        upstream.close()
    }

    private data class ByteRange(val endExclusive: Long, val total: Long)

    private companion object {
        const val CHUNK_BYTES = 8L * 1024 * 1024
        val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
    }
}
