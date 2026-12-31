package com.junkfood.seal

import com.junkfood.seal.util.MediaDownloadIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadIntegrityTest {
    @Test
    fun parsesAndValidatesResumeRanges() {
        val range = MediaDownloadIntegrity.parseContentRange("bytes 100-199/1000")
        requireNotNull(range)
        assertEquals(100L, range.start)
        assertEquals(199L, range.endInclusive)
        assertEquals(1000L, range.total)
        assertEquals(100L, range.length)
        assertTrue(range.matchesResumeOffset(100L))
        assertTrue(range.matchesBodyLength(100L))
        assertFalse(range.matchesBodyLength(99L))
        assertFalse(range.matchesBodyLength(101L))
        assertFalse(range.matchesResumeOffset(99L))
    }

    @Test
    fun rejectsMalformedOrUnsafeRanges() {
        listOf(
            null,
            "",
            "bytes */1000",
            "bytes 100-99/1000",
            "bytes 100-1000/1000",
            "bytes 100-199/*",
            "items 100-199/1000",
            "bytes 100-199/0",
        ).forEach { assertNull(MediaDownloadIntegrity.parseContentRange(it)) }
    }

    @Test
    fun acceptsUnknownContentLengthButRejectsKnownMismatch() {
        assertTrue(MediaDownloadIntegrity.isReportedBodyLengthConsistent(-1L, 100L))
        assertTrue(MediaDownloadIntegrity.isReportedBodyLengthConsistent(100L, 100L))
        assertFalse(MediaDownloadIntegrity.isReportedBodyLengthConsistent(99L, 100L))
        assertFalse(MediaDownloadIntegrity.isReportedBodyLengthConsistent(101L, 100L))
    }

    @Test
    fun checksExpectedFileLength() {
        assertTrue(MediaDownloadIntegrity.isComplete(1000L, 1000L))
        assertFalse(MediaDownloadIntegrity.isComplete(999L, 1000L))
        assertTrue(MediaDownloadIntegrity.isComplete(1000L, null))
        assertFalse(MediaDownloadIntegrity.isComplete(0L, null))
    }
    @Test
    fun verifiesServerProvidedSha256AndMd5Digests() {
        val file = java.io.File.createTempFile("fetch-integrity", ".bin")
        try {
            file.writeText("hello")
            assertEquals(
                com.junkfood.seal.util.DigestVerification.VERIFIED,
                MediaDownloadIntegrity.verifyFileDigest(
                    file,
                    "sha-512=:m3HSJL1i83hdltRq0+o9czGb+8KJDKra4t/3JRlnPKcjI8PZm6XBHXx6zG4UuMXaDEZjR1wuXDre9G9zvN7AQw==:",
                    null,
                    null,
                ),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.VERIFIED,
                MediaDownloadIntegrity.verifyFileDigest(
                    file,
                    null,
                    "sha-256=LPJNul+wow4m6DsqxbninhsWHlwfp0JecwQzYpOLmCQ=",
                    null,
                ),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.VERIFIED,
                MediaDownloadIntegrity.verifyFileDigest(file, null, null, "XUFAKrxLKna5cZ2REBfFkg=="),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.MISMATCH,
                MediaDownloadIntegrity.verifyFileDigest(file, null, "sha-256=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", null),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.MALFORMED,
                MediaDownloadIntegrity.verifyFileDigest(file, null, "sha-256=not-base64", null),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.MALFORMED,
                MediaDownloadIntegrity.verifyFileDigest(file, "sha-512=:too-short:", null, null),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.NOT_PROVIDED,
                MediaDownloadIntegrity.verifyFileDigest(file, null, null, null),
            )
            assertEquals(
                com.junkfood.seal.util.DigestVerification.NOT_PROVIDED,
                MediaDownloadIntegrity.verifyFileDigest(file, null, "sha-512=unsupported-by-fetch", null),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun diagnosesPartialDownloadRecoveryStates() {
        assertEquals(com.junkfood.seal.util.PartialDownloadState.EMPTY, MediaDownloadIntegrity.inspectPartial(0L, 100L).state)
        assertEquals(com.junkfood.seal.util.PartialDownloadState.IN_PROGRESS, MediaDownloadIntegrity.inspectPartial(40L, 100L).state)
        assertEquals(com.junkfood.seal.util.PartialDownloadState.COMPLETE, MediaDownloadIntegrity.inspectPartial(100L, 100L).state)
        assertEquals(com.junkfood.seal.util.PartialDownloadState.OVERSIZED, MediaDownloadIntegrity.inspectPartial(101L, 100L).state)
        assertEquals(com.junkfood.seal.util.PartialDownloadState.UNKNOWN_TOTAL, MediaDownloadIntegrity.inspectPartial(40L, null).state)
    }

}
