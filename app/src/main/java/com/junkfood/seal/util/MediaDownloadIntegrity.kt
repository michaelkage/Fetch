package com.junkfood.seal.util

import java.io.IOException

/**
 * Parsed HTTP byte range metadata used to decide whether a partial file can be resumed safely.
 */
internal data class MediaByteRange(
    val start: Long,
    val endInclusive: Long,
    val total: Long,
) {
    val length: Long
        get() = endInclusive - start + 1L

    fun matchesBodyLength(bodyLength: Long): Boolean = bodyLength >= 0L && bodyLength == length

    fun matchesResumeOffset(offset: Long): Boolean =
        offset > 0L &&
            start == offset &&
            endInclusive >= start &&
            total > offset &&
            endInclusive < total
}

internal class InvalidMediaRangeException(message: String) : IOException(message)

internal object MediaDownloadIntegrity {
    private val contentRangePattern = Regex("""^bytes (\d+)-(\d+)/(\d+)$""")

    fun parseContentRange(value: String?): MediaByteRange? {
        val match = contentRangePattern.matchEntire(value?.trim().orEmpty()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        if (start < 0L || end < start || total <= 0L || end >= total) return null
        return MediaByteRange(start, end, total)
    }

    /** A negative reported length means the server did not provide Content-Length. */
    fun isReportedBodyLengthConsistent(reportedLength: Long, expectedLength: Long): Boolean =
        reportedLength < 0L || reportedLength == expectedLength

    fun isComplete(actualBytes: Long, expectedBytes: Long?): Boolean =
        actualBytes > 0L && (expectedBytes == null || expectedBytes <= 0L || actualBytes == expectedBytes)
}
