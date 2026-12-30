package com.junkfood.seal

import com.junkfood.seal.util.ResumeValidatorStore
import org.junit.Assert.*
import org.junit.Test

class ResumeValidatorTest {
    @Test fun prefersStrongEtagAndRejectsWeakEtag() {
        assertEquals("\"v2\"", ResumeValidatorStore.fromHeaders("\"v2\"", "Wed, 21 Oct 2015 07:28:00 GMT")?.ifRangeValue())
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", ResumeValidatorStore.fromHeaders("W/\"v2\"", "Wed, 21 Oct 2015 07:28:00 GMT")?.ifRangeValue())
        assertNull(ResumeValidatorStore.fromHeaders("W/\"v2\"", null))
    }

    @Test fun detectsChangedOrMissingSavedValidator() {
        val etag = requireNotNull(ResumeValidatorStore.fromHeaders("\"a\"", null))
        assertTrue(etag.matches("\"a\"", null))
        assertFalse(etag.matches("\"b\"", null))
        assertFalse(etag.matches(null, null))
        val modified = requireNotNull(ResumeValidatorStore.fromHeaders(null, "Mon, 01 Jan 2024 00:00:00 GMT"))
        assertTrue(modified.matches(null, "Mon, 01 Jan 2024 00:00:00 GMT"))
        assertFalse(modified.matches(null, "Tue, 02 Jan 2024 00:00:00 GMT"))
    }

    @Test fun acceptsLegacyPartialsWithoutValidator() {
        assertTrue(requireNotNull(ResumeValidatorStore.fromHeaders(null, null)).matches(null, null))
    }
}
