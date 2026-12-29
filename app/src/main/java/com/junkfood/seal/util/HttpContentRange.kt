package com.junkfood.seal.util

import java.io.IOException

/**
 * A validated byte range from an HTTP 206 Content-Range response.
 * The body length is checked separately because a valid header alone cannot prove
 * that the server transferred the number of bytes it advertised.
 */
internal data class HttpContentRange(
    val start: Long,
    val endInclusive: Long,
    val total: Long,
) {
    val length: Long
        get() = endInclusive - start + 1L

    fun matchesBodyLength(bodyLength: Long): Boolean = bodyLength >= 0L && bodyLength == length

    companion object {
        private val pattern = Regex("""^bytes (\d+)-(\d+)/(\d+)$""")

        fun parse(value: String): HttpContentRange? {
            val match = pattern.matchEntire(value.trim()) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].toLongOrNull() ?: return null
            if (end < start || total <= end) return null
            return HttpContentRange(start, end, total)
        }
    }
}

internal class InvalidContentRangeException(message: String) : IOException(message)
