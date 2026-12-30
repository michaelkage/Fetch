package com.junkfood.seal

import com.junkfood.seal.util.RecoveryRetryPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryRetryPolicyTest {
    @Test fun retriesTransientTransportAndServerFailures() {
        assertTrue(RecoveryRetryPolicy.isRetryable("Connection reset by peer"))
        assertTrue(RecoveryRetryPolicy.isRetryable("HTTP 503 temporarily unavailable"))
        assertTrue(RecoveryRetryPolicy.isRetryable("HTTP 429 too many requests"))
        assertTrue(RecoveryRetryPolicy.isRetryable("Download interrupted"))
    }
    @Test fun keepsAuthenticationAndPermanentContentFailuresOutOfBulkRetry() {
        assertFalse(RecoveryRetryPolicy.isRetryable("HTTP 403 login required"))
        assertFalse(RecoveryRetryPolicy.isRetryable("Unsupported URL"))
        assertFalse(RecoveryRetryPolicy.isRetryable("Video unavailable"))
        assertFalse(RecoveryRetryPolicy.isRetryable("No formats found"))
    }
    @Test fun doesNotGuessForUnknownFailures() {
        assertFalse(RecoveryRetryPolicy.isRetryable(""))
        assertFalse(RecoveryRetryPolicy.isRetryable("Something went wrong"))
    }
}
