package com.junkfood.seal.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpContentRangeTest {
    @Test
    fun parsesValidRangeAndComputesExactBodyLength() {
        val range = HttpContentRange.parse("bytes 100-199/500")

        assertEquals(100L, range?.start)
        assertEquals(199L, range?.endInclusive)
        assertEquals(500L, range?.total)
        assertEquals(100L, range?.length)
        assertTrue(range?.matchesBodyLength(100L) == true)
        assertFalse(range?.matchesBodyLength(99L) == true)
        assertFalse(range?.matchesBodyLength(101L) == true)
    }

    @Test
    fun rejectsMalformedAndInconsistentRanges() {
        assertNull(HttpContentRange.parse(""))
        assertNull(HttpContentRange.parse("bytes */500"))
        assertNull(HttpContentRange.parse("bytes 100-99/500"))
        assertNull(HttpContentRange.parse("bytes 100-500/500"))
        assertNull(HttpContentRange.parse("bytes 100-199/*"))
        assertNull(HttpContentRange.parse("bytes 100-199/500 trailing"))
    }

    @Test
    fun rejectsNumbersOutsideLongRange() {
        assertNull(HttpContentRange.parse("bytes 0-9223372036854775808/9223372036854775809"))
    }
}
