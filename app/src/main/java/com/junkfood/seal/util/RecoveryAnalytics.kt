package com.junkfood.seal.util

import com.junkfood.seal.download.Task

internal data class RecoveryAnalyticsSnapshot(
    val retryAttempts: Int,
    val recoveredDownloads: Int,
    val failedDownloads: Int,
    val integrityWarnings: Int,
)

internal object RecoveryAnalytics {
    fun summarize(states: Collection<Task.State>): RecoveryAnalyticsSnapshot {
        val events = states.flatMap { it.recoveryHistory }
        return RecoveryAnalyticsSnapshot(
            retryAttempts = states.sumOf { it.recoveryAttempts },
            recoveredDownloads = events.count { it.result.equals("Completed", ignoreCase = true) },
            failedDownloads = events.count { it.result.equals("Failed", ignoreCase = true) },
            integrityWarnings =
                events.count {
                    val details = it.details.lowercase()
                    "checksum" in details || "corrupt" in details || "integrity" in details
                },
        )
    }
}
