package com.junkfood.seal.ui.page.settings.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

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

internal enum class CookieSessionProbeStatus(val label: String) {
    VALID("Session appears valid · authenticated page responded"),
    LOGIN_REQUIRED("Login required · refresh cookies"),
    CHALLENGE("Site challenge or access restriction"),
    NO_COOKIES("No active cookies to check"),
    INCONCLUSIVE("Could not confirm this session"),
}

internal data class CookieSessionProbeResult(
    val platform: String,
    val status: CookieSessionProbeStatus,
    val httpCode: Int? = null,
) {
    val requiresCookieRefresh: Boolean
        get() = status == CookieSessionProbeStatus.LOGIN_REQUIRED || status == CookieSessionProbeStatus.NO_COOKIES

    val guidance: String
        get() =
            when (status) {
                CookieSessionProbeStatus.VALID ->
                    "The site returned an authenticated page. This is a good sign, but the downloader may still be blocked on individual posts."
                CookieSessionProbeStatus.LOGIN_REQUIRED ->
                    "This session was redirected to sign-in or returned a login page. Refresh this platform's cookies, then check again."
                CookieSessionProbeStatus.CHALLENGE ->
                    "The site is asking for verification or restricting automated access. Open the site normally, complete any challenge, then regenerate cookies if needed."
                CookieSessionProbeStatus.NO_COOKIES ->
                    "No unexpired cookies match this site's login page. Generate a cookie profile for this exact platform."
                CookieSessionProbeStatus.INCONCLUSIVE ->
                    "The site did not provide a reliable answer. Rate limits, server errors and network problems do not prove that the login expired."
            }
}

internal object CookieSessionHealth {
    private data class Platform(
        val name: String,
        val domains: Set<String>,
        val sessionNames: Set<String>,
        val probeUrl: String,
    )

    private val platforms =
        listOf(
            Platform("TikTok", setOf("tiktok.com"), setOf("sessionid", "sessionid_ss", "sid_tt"), "https://www.tiktok.com/setting"),
            Platform("Instagram", setOf("instagram.com"), setOf("sessionid"), "https://www.instagram.com/accounts/edit/"),
            Platform("Facebook", setOf("facebook.com"), setOf("c_user", "xs"), "https://www.facebook.com/me/"),
            Platform("Pinterest", setOf("pinterest.com"), setOf("_pinterest_sess"), "https://www.pinterest.com/settings/"),
            Platform("Snapchat", setOf("snapchat.com"), setOf("web_session"), "https://accounts.snapchat.com/accounts/welcome"),
            Platform("YouTube / Google", setOf("youtube.com", "google.com"), setOf("sapisid", "sid", "hsid", "ssid", "__secure-3psid"), "https://myaccount.google.com/"),
        )

    private val probeClient =
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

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

    /** Sends a short authenticated-page request to the platform itself. Cookie values are never logged or returned. */
    fun probe(
        platformName: String,
        cookies: List<Cookie>,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
    ): CookieSessionProbeResult {
        val platform = platforms.firstOrNull { it.name == platformName }
            ?: return CookieSessionProbeResult(platformName, CookieSessionProbeStatus.INCONCLUSIVE)
        val probeUri = runCatching { java.net.URI(platform.probeUrl) }.getOrNull()
            ?: return CookieSessionProbeResult(platformName, CookieSessionProbeStatus.INCONCLUSIVE)
        val probeHost = probeUri.host.lowercase()
        val probePath = probeUri.path.ifBlank { "/" }
        val activeCookies =
            cookies.filter { cookie ->
                val host = cookie.domain.trimStart('.').lowercase()
                val matchesDomain = probeHost == host || probeHost.endsWith(".$host")
                val isActive = cookie.expiry == 0L || cookie.expiry > nowSeconds
                val cookiePath = cookie.path.ifBlank { "/" }
                val matchesPath =
                    probePath.startsWith(cookiePath) &&
                        (cookiePath == "/" || cookiePath.endsWith("/") || probePath.length == cookiePath.length ||
                            probePath.getOrNull(cookiePath.length) == '/')
                matchesDomain && matchesPath && isActive && cookie.name.isNotBlank() && cookie.value.isNotBlank() &&
                    !cookie.name.contains('\r') && !cookie.name.contains('\n') &&
                    !cookie.value.contains('\r') && !cookie.value.contains('\n')
            }
        if (activeCookies.isEmpty()) {
            return CookieSessionProbeResult(platformName, CookieSessionProbeStatus.NO_COOKIES)
        }
        val cookieHeader = activeCookies.joinToString("; ") { "${it.name}=${it.value}" }
        return try {
            val request =
                Request.Builder()
                    .url(platform.probeUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 Chrome/121.0.0.0 Mobile Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Cookie", cookieHeader)
                    .build()
            probeClient.newCall(request).execute().use { response ->
                val location = response.header("Location").orEmpty()
                val bodyPrefix =
                    response.body?.source()?.let { source ->
                        source.request(32 * 1024L)
                        source.buffer.clone().readUtf8()
                    }.orEmpty()
                CookieSessionProbeResult(
                    platform = platformName,
                    status = classifyProbeResponse(response.code, location, bodyPrefix),
                    httpCode = response.code,
                )
            }
        } catch (_: Exception) {
            CookieSessionProbeResult(platformName, CookieSessionProbeStatus.INCONCLUSIVE)
        }
    }

    internal fun classifyProbeResponse(code: Int, location: String, body: String): CookieSessionProbeStatus {
        val responseText = (location + " " + body).lowercase()
        val challengeMarkers =
            listOf("checkpoint", "challenge_required", "challenge/", "captcha", "verify you are human")
        val loginMarkers =
            listOf(
                "/accounts/login",
                "login_required",
                "sign in to continue",
                "login-form",
                "accounts.google.com/signin",
                "type=\"password\"",
                "name=\"password\"",
            )
        return when {
            challengeMarkers.any(responseText::contains) || code == 403 ->
                CookieSessionProbeStatus.CHALLENGE
            loginMarkers.any(responseText::contains) || code == 401 ->
                CookieSessionProbeStatus.LOGIN_REQUIRED
            code == 429 || code in 500..599 || code in 300..399 ->
                CookieSessionProbeStatus.INCONCLUSIVE
            code in 200..299 -> CookieSessionProbeStatus.VALID
            else -> CookieSessionProbeStatus.INCONCLUSIVE
        }
    }
}
