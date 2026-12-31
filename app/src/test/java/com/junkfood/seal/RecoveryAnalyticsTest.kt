package com.junkfood.seal

import com.junkfood.seal.download.Task
import com.junkfood.seal.download.Task.DownloadState
import com.junkfood.seal.download.Task.ViewState
import com.junkfood.seal.util.RecoveryAnalytics
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryAnalyticsTest {
    @Test
    fun aggregatesRetryOutcomesAndIntegrityWarnings() {
        val state =
            Task.State(
                downloadState = DownloadState.Idle,
                videoInfo = null,
                viewState = ViewState(),
                recoveryAttempts = 3,
                recoveryHistory =
                    listOf(
                        Task.RecoveryEvent(1L, "Retry", "Started"),
                        Task.RecoveryEvent(2L, "Retry", "Failed", "Checksum mismatch; discarded damaged file."),
                        Task.RecoveryEvent(3L, "Retry", "Completed", "Download completed."),
                    ),
            )
        val result = RecoveryAnalytics.summarize(listOf(state))
        assertEquals(3, result.retryAttempts)
        assertEquals(1, result.recoveredDownloads)
        assertEquals(1, result.failedDownloads)
        assertEquals(1, result.integrityWarnings)
    }

    @Test
    fun handlesEmptyHistory() {
        val result = RecoveryAnalytics.summarize(emptyList())
        assertEquals(0, result.retryAttempts)
        assertEquals(0, result.recoveredDownloads)
        assertEquals(0, result.failedDownloads)
        assertEquals(0, result.integrityWarnings)
    }
}
