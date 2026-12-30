package com.junkfood.seal.util

import java.util.Locale

/** Conservative retry classification: unknown and user-action failures are never bulk-retried. */
object RecoveryRetryPolicy {
    private val permanentMarkers = listOf(
        "http 400", "http 401", "http 403", "http 404", "http 405", "http 410",
        "unauthorized", "forbidden", "login required", "sign in", "authentication",
        "private", "checkpoint", "challenge", "captcha", "geo-restricted",
        "not available in your country", "unsupported url", "no suitable extractor",
        "no formats found", "requested format is not available", "video unavailable",
        "content unavailable", "removed by the uploader", "copyright",
    )
    private val transientMarkers = listOf(
        "timed out", "timeout", "connection reset", "connection refused",
        "network is unreachable", "unable to download webpage", "http 429",
        "too many requests", "rate limit", "http 500", "http 502", "http 503",
        "http 504", "temporarily unavailable", "unexpected eof", "download interrupted",
        "media download was interrupted", "temporary failure", "server error",
    )
    fun isRetryable(throwable: Throwable): Boolean =
        isRetryable(generateSequence(throwable) { it.cause }.mapNotNull { it.message }.joinToString(" "))
    fun isRetryable(message: String): Boolean {
        val normalized = message.lowercase(Locale.ROOT)
        if (normalized.isBlank() || permanentMarkers.any(normalized::contains)) return false
        return transientMarkers.any(normalized::contains)
    }
}
