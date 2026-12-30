package com.junkfood.seal

import com.junkfood.seal.ui.page.settings.network.Cookie
import com.junkfood.seal.ui.page.settings.network.CookieSessionHealth
import org.junit.Assert.assertEquals
import org.junit.Test

class CookieSessionHealthTest {
    @Test
    fun recognisesSessionMarkersWithoutExposingCookieValues() {
        val health =
            CookieSessionHealth.inspect(
                listOf(
                    Cookie(".instagram.com", "sessionid", "private-value", "/", true, 0L),
                    Cookie(".instagram.com", "csrftoken", "another-private-value", "/", true, 0L),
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
                listOf(Cookie(".facebook.com", "c_user", "private-value", "/", true, 1L)),
                nowSeconds = 1_800_000_000L,
            ).first { it.platform == "Facebook" }

        assertEquals(0, health.activeCookies)
        assertEquals(1, health.expiredCookies)
        assertEquals("Saved cookies expired · sign in again", health.status)
    }
}
