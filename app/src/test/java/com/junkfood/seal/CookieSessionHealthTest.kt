package com.junkfood.seal

import com.junkfood.seal.ui.page.settings.network.Cookie
import com.junkfood.seal.ui.page.settings.network.CookieSessionHealth
import com.junkfood.seal.ui.page.settings.network.CookieSessionProbeStatus
import com.junkfood.seal.ui.page.settings.network.CookieSessionProbeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieSessionHealthTest {
    @Test
    fun providesPlatformSpecificLoginRecoveryDestinations() {
        assertEquals("https://www.instagram.com/accounts/login/", CookieSessionHealth.loginUrl("Instagram"))
        assertEquals("https://www.facebook.com/login/", CookieSessionHealth.loginUrl("Facebook"))
        assertEquals("https://www.pinterest.com/login/", CookieSessionHealth.loginUrl("Pinterest"))
        assertNull(CookieSessionHealth.loginUrl("Unknown"))
    }

    @Test
    fun recognisesSessionMarkersWithoutExposingCookieValues() {
        val health =
            CookieSessionHealth.inspect(
                listOf(
                    Cookie(domain = ".instagram.com", name = "sessionid", value = "private-value", path = "/", secure = true, expiry = 0L),
                    Cookie(domain = ".instagram.com", name = "csrftoken", value = "another-private-value", path = "/", secure = true, expiry = 0L),
                ),
                nowSeconds = 1_800_000_000L,
            ).first { it.platform == "Instagram" }

        assertEquals(2, health.activeCookies)
        assertEquals(1, health.activeSessionMarkers)
        assertEquals("Session cookie found · validity not confirmed", health.status)
    }

    @Test
    fun distinguishesExpiredCookiesFromMissingSessionMarkers() {
        val health =
            CookieSessionHealth.inspect(
                listOf(Cookie(domain = ".facebook.com", name = "c_user", value = "private-value", path = "/", secure = true, expiry = 1L)),
                nowSeconds = 1_800_000_000L,
            ).first { it.platform == "Facebook" }

        assertEquals(0, health.activeCookies)
        assertEquals(1, health.expiredCookies)
        assertEquals("Saved cookies expired · sign in again", health.status)
    }

    @Test
    fun classifiesLiveSessionProbeResponsesWithoutTreatingRateLimitsAsExpired() {
        assertEquals(CookieSessionProbeStatus.VALID, CookieSessionHealth.classifyProbeResponse(200, "", "<html>account settings</html>"))
        assertEquals(CookieSessionProbeStatus.LOGIN_REQUIRED, CookieSessionHealth.classifyProbeResponse(302, "/accounts/login/", ""))
        assertEquals(CookieSessionProbeStatus.CHALLENGE, CookieSessionHealth.classifyProbeResponse(403, "", "checkpoint_required"))
        assertEquals(CookieSessionProbeStatus.INCONCLUSIVE, CookieSessionHealth.classifyProbeResponse(429, "", "rate limited"))
        assertEquals(CookieSessionProbeStatus.INCONCLUSIVE, CookieSessionHealth.classifyProbeResponse(503, "", "temporarily unavailable"))
        assertEquals(CookieSessionProbeStatus.LOGIN_REQUIRED, CookieSessionHealth.classifyProbeResponse(200, "", "<form><input type=\"password\"></form>"))
        assertEquals(CookieSessionProbeStatus.CHALLENGE, CookieSessionHealth.classifyProbeResponse(403, "", ""))
    }

    @Test
    fun providesActionableGuidanceWithoutTreatingRateLimitsAsExpiredLogins() {
        val login = CookieSessionProbeResult("Instagram", CookieSessionProbeStatus.LOGIN_REQUIRED)
        val challenge = CookieSessionProbeResult("Facebook", CookieSessionProbeStatus.CHALLENGE)
        val limited = CookieSessionProbeResult("Pinterest", CookieSessionProbeStatus.INCONCLUSIVE)
        assertTrue(login.guidance.contains("Refresh"))
        assertTrue(challenge.guidance.contains("complete any challenge"))
        assertTrue(limited.guidance.contains("do not prove"))
        assertTrue(login.requiresCookieRefresh)
        assertFalse(challenge.requiresCookieRefresh)
        assertFalse(limited.requiresCookieRefresh)
        assertFalse(CookieSessionProbeResult("TikTok", CookieSessionProbeStatus.NO_COOKIES).requiresCookieRefresh)
    }

    @Test
    fun respectsCookiePathScopeAndSkipsNetworkWhenNoCookiesApply() {
        val pathMismatch =
            CookieSessionHealth.probe(
                "Instagram",
                listOf(Cookie(domain = ".instagram.com", name = "sessionid", value = "valid-looking", path = "/api", secure = true, expiry = 0L)),
                nowSeconds = 1_800_000_000L,
            )
        val expired =
            CookieSessionHealth.probe(
                "Instagram",
                listOf(Cookie(domain = ".instagram.com", name = "sessionid", value = "expired", path = "/", secure = true, expiry = 1L)),
                nowSeconds = 1_800_000_000L,
            )
        val crossDomain =
            CookieSessionHealth.probe(
                "YouTube / Google",
                listOf(Cookie(domain = ".youtube.com", name = "SID", value = "must-not-leak-to-google", path = "/", secure = true, expiry = 0L)),
                nowSeconds = 1_800_000_000L,
            )
        assertEquals(CookieSessionProbeStatus.NO_COOKIES, pathMismatch.status)
        assertEquals(CookieSessionProbeStatus.NO_COOKIES, expired.status)
        assertEquals(CookieSessionProbeStatus.NO_COOKIES, crossDomain.status)
    }
}
