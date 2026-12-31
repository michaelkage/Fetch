package com.junkfood.seal.util

import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal data class MediaByteRange(
    val start: Long,
    val endInclusive: Long,
    val total: Long,
) {
    val length: Long
        get() = endInclusive - start + 1L

    fun matchesBodyLength(bodyLength: Long): Boolean = bodyLength >= 0L && bodyLength == length

    fun matchesResumeOffset(offset: Long): Boolean =
        offset > 0L && start == offset && endInclusive >= start && total > offset && endInclusive < total
}

internal class InvalidMediaRangeException(message: String) : IOException(message)

internal enum class PartialDownloadState { EMPTY, IN_PROGRESS, COMPLETE, OVERSIZED, UNKNOWN_TOTAL }

internal data class PartialDownloadDiagnostic(
    val state: PartialDownloadState,
    val actualBytes: Long,
    val expectedBytes: Long?,
) {
    val message: String
        get() =
            when (state) {
                PartialDownloadState.EMPTY -> "No bytes have been saved yet."
                PartialDownloadState.IN_PROGRESS ->
                    "Download interrupted at $actualBytes of $expectedBytes bytes. The partial file is resumable."
                PartialDownloadState.COMPLETE -> "All expected bytes have been received."
                PartialDownloadState.OVERSIZED ->
                    "The partial file has $actualBytes bytes, exceeding the expected $expectedBytes bytes."
                PartialDownloadState.UNKNOWN_TOTAL ->
                    "The server did not report a total size; $actualBytes bytes were received."
            }
}

internal enum class DigestVerification { NOT_PROVIDED, VERIFIED, MISMATCH, MALFORMED }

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

    fun isReportedBodyLengthConsistent(reportedLength: Long, expectedLength: Long): Boolean =
        reportedLength < 0L || reportedLength == expectedLength

    fun isComplete(actualBytes: Long, expectedBytes: Long?): Boolean =
        actualBytes > 0L && (expectedBytes == null || expectedBytes <= 0L || actualBytes == expectedBytes)

    fun inspectPartial(actualBytes: Long, expectedBytes: Long?): PartialDownloadDiagnostic {
        val actual = actualBytes.coerceAtLeast(0L)
        val state =
            when {
                actual == 0L -> PartialDownloadState.EMPTY
                expectedBytes == null || expectedBytes <= 0L -> PartialDownloadState.UNKNOWN_TOTAL
                actual > expectedBytes -> PartialDownloadState.OVERSIZED
                actual == expectedBytes -> PartialDownloadState.COMPLETE
                else -> PartialDownloadState.IN_PROGRESS
            }
        return PartialDownloadDiagnostic(state, actual, expectedBytes)
    }

    /** Verifies whole-response digests. Call only for a full response, never a 206 segment. */
    fun verifyFileDigest(
        file: File,
        contentDigest: String?,
        digest: String?,
        contentMd5: String?,
    ): DigestVerification {
        val sha512 =
            parseSha512(contentDigest, structured = true)
                ?: parseSha512(digest, structured = false)
        val sha256 =
            parseSha256(contentDigest, structured = true)
                ?: parseSha256(digest, structured = false)
        val md5 = parseMd5(contentMd5)
        val hasSupportedHeader =
            contentDigest.orEmpty().contains("sha-512=", ignoreCase = true) ||
                contentDigest.orEmpty().contains("sha-256=", ignoreCase = true) ||
                digest.orEmpty().contains("sha-512=", ignoreCase = true) ||
                digest.orEmpty().contains("sha-256=", ignoreCase = true) ||
                !contentMd5.isNullOrBlank()
        val expected =
            sha512?.let { "SHA-512" to it }
                ?: sha256?.let { "SHA-256" to it }
                ?: md5?.let { "MD5" to it }
                ?: return if (hasSupportedHeader) DigestVerification.MALFORMED else DigestVerification.NOT_PROVIDED
        val actual =
            MessageDigest.getInstance(expected.first).run {
                file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        update(buffer, 0, count)
                    }
                }
                digest()
            }
        return if (MessageDigest.isEqual(actual, expected.second)) {
            DigestVerification.VERIFIED
        } else {
            DigestVerification.MISMATCH
        }
    }

    private fun parseSha512(header: String?, structured: Boolean): ByteArray? {
        val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val encoded =
            (if (structured) {
                Regex("""(?:^|,)\\s*sha-512=:([^:]+):""", RegexOption.IGNORE_CASE)
                    .find(value)?.groupValues?.getOrNull(1)
            } else {
                value.split(',').firstNotNullOfOrNull { part ->
                    val token = part.trim()
                    if (token.startsWith("sha-512=", ignoreCase = true)) token.substringAfter('=').trim() else null
                }
            }) ?: return null
        val bytes = decodeBase64(encoded) ?: return null
        return bytes.takeIf { it.size == 64 }
    }

    private fun parseSha256(header: String?, structured: Boolean): ByteArray? {
        val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val encoded =
            (if (structured) {
                Regex("""(?:^|,)\s*sha-256=:([^:]+):""", RegexOption.IGNORE_CASE)
                    .find(value)?.groupValues?.getOrNull(1)
            } else {
                value.split(',').firstNotNullOfOrNull { part ->
                    val token = part.trim()
                    if (token.startsWith("sha-256=", ignoreCase = true)) token.substringAfter('=').trim() else null
                }
            }) ?: return null
        val bytes = decodeBase64(encoded) ?: return null
        return bytes.takeIf { it.size == 32 }
    }

    private fun parseMd5(header: String?): ByteArray? {
        val encoded = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val bytes = decodeBase64(encoded) ?: return null
        return bytes.takeIf { it.size == 16 }
    }

    /** Small RFC 4648 decoder so digest checks work on the app's API 24 minimum. */
    private fun decodeBase64(value: String): ByteArray? {
        val clean = value.filterNot(Char::isWhitespace)
        if (clean.isEmpty() || clean.length % 4 != 0) return null
        val padding =
            when {
                clean.endsWith("==") -> 2
                clean.endsWith("=") -> 1
                else -> 0
            }
        val payload = clean.dropLast(padding)
        if (payload.any { it == '=' }) return null
        val output = ByteArray((clean.length / 4) * 3 - padding)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        var accumulator = 0
        var bitCount = 0
        var outputIndex = 0
        for (character in payload) {
            val valueIndex = alphabet.indexOf(character)
            if (valueIndex < 0) return null
            accumulator = (accumulator shl 6) or valueIndex
            bitCount += 6
            if (bitCount >= 8) {
                bitCount -= 8
                if (outputIndex >= output.size) return null
                output[outputIndex++] = ((accumulator shr bitCount) and 0xff).toByte()
                accumulator = accumulator and ((1 shl bitCount) - 1)
            }
        }
        if (outputIndex != output.size) return null
        return output
    }
}
