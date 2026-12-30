package com.junkfood.seal.ui.page.settings.network

internal data class CookiePlatformHealth(
    val platform: String,
    val activeCookies: Int,
    val expiredCookies: Int,
    val activeSessionMarkers: Int,
) {
    val status: String
        get() =
            when {
                activeSessionMarkers > 0 -> "Session cookie found · validity not confirmed"
                activeCookies > 0 -> "Cookies found · login may need refreshing"
                expiredCookies > 0 -> "Saved cookies expired · sign in again"
                else -> "No saved cookies"
            }
}

/**
 * Checks cookie expiry and known login-cookie markers without exposing cookie values.
 * A marker is only a hint: the platform must still accept the session at request time.
 */
internal object CookieSessionHealth {
    private data class Platform(
        val name: String,
        val domains: Set<String>,
        val sessionNames: Set<String>,
    )

    private val platforms =
        listOf(
            Platform("TikTok", setOf("tiktok.com"), setOf("sessionid", "sessionid_ss", "sid_tt")),
            Platform("Instagram", setOf("instagram.com"), setOf("sessionid")),
            Platform("Facebook", setOf("facebook.com"), setOf("c_user", "xs")),
            Platform("Pinterest", setOf("pinterest.com"), setOf("_pinterest_sess")),
            Platform("Snapchat", setOf("snapchat.com"), setOf("web_session")),
            Platform(
                "YouTube / Google",
                setOf("youtube.com", "google.com"),
                setOf("sapisid", "sid", "hsid", "ssid", "__secure-3psid"),
            ),
        )

    fun loginUrl(platform: String): String? =
        when (platform) {
            "TikTok" -> "https://www.tiktok.com/login"
            "Instagram" -> "https://www.instagram.com/accounts/login/"
            "Facebook" -> "https://www.facebook.com/login/"
            "Pinterest" -> "https://www.pinterest.com/login/"
            "Snapchat" -> "https://accounts.snapchat.com/"
            "YouTube / Google" -> "https://accounts.google.com/"
            else -> null
        }

    fun inspect(cookies: List<Cookie>, nowSeconds: Long = System.currentTimeMillis() / 1000L): List<CookiePlatformHealth> =
        platforms.map { platform ->
            val matching =
                cookies.filter { cookie ->
                    val host = cookie.domain.trimStart('.').lowercase()
                    platform.domains.any { domain -> host == domain || host.endsWith(".$domain") }
                }
            val active = matching.filter { it.expiry == 0L || it.expiry > nowSeconds }
            val activeNames = active.map { it.name.lowercase() }.toSet()
            CookiePlatformHealth(
                platform = platform.name,
                activeCookies = active.size,
                expiredCookies = matching.size - active.size,
                activeSessionMarkers = activeNames.count(platform.sessionNames::contains),
            )
        }
}
