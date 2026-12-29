package com.junkfood.seal.util

import android.webkit.CookieManager
import com.junkfood.seal.App.Companion.context
import com.junkfood.seal.util.FileUtil.getCookiesFile
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Best-effort native resolver for public Snapchat Spotlight and shared Snap links.
 * yt-dlp remains the fallback when Snapchat changes the page's Next.js payload.
 */
object SnapchatSpotlightResolver {
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val client =
        OkHttpClient.Builder()
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val supportedUrl =
        Regex(
            """https?://(?:www\.)?snapchat\.com/(?:spotlight/[\w-]+|t/[A-Za-z0-9]+|@[^/]+/spotlight/[\w-]+)""",
            RegexOption.IGNORE_CASE,
        )

    fun canHandle(url: String): Boolean = supportedUrl.containsMatchIn(url)

    fun resolve(url: String, taskKey: String = url): Result<PlaylistResult> = runCatching {
        if (!canHandle(url)) throw IOException("This is not a public Snapchat Spotlight or shared Snap URL.")

        val requestBuilder =
            Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "https://www.snapchat.com/")

        cookieHeader()?.let { requestBuilder.header("Cookie", it) }

        val call = client.newCall(requestBuilder.build())
        activeCalls[taskKey] = call
        val responseHtml =
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Snapchat returned HTTP ${response.code}. The Spotlight may be unavailable or require a session.")
                    }
                    response.body?.string() ?: throw IOException("Snapchat returned an empty page.")
                }
            } finally {
                activeCalls.remove(taskKey)
            }

        val jsonCandidates = extractJsonScripts(responseHtml)
        val stories =
            jsonCandidates.firstNotNullOfOrNull { payload ->
                runCatching { findSpotlightStories(JSONObject(payload)) }.getOrNull()
            } ?: throw IOException("Snapchat did not expose Spotlight media details in this page.")

        val wrapper = stories.optJSONObject(0)
            ?: throw IOException("Snapchat returned an empty Spotlight post.")
        val story = wrapper.optJSONObject("story") ?: wrapper
        val snap = story.optJSONArray("snapList")?.optJSONObject(0)
        val metadata = wrapper.optJSONObject("metadata")?.optJSONObject("videoMetadata")
            ?: story.optJSONObject("videoMetadata")

        val snapUrls = story.optJSONObject("snapUrls")
        val mediaUrl =
            snap?.optString("mediaUrl").orEmpty()
                .ifBlank { snapUrls?.optString("mediaUrl").orEmpty() }
                .ifBlank { metadata?.optString("contentUrl").orEmpty() }
        if (!mediaUrl.startsWith("http")) {
            throw IOException("Snapchat did not provide a direct video file for this Spotlight.")
        }
        if (mediaUrl.contains(".m3u8", ignoreCase = true) || mediaUrl.contains(".mpd", ignoreCase = true)) {
            throw IOException("Snapchat returned a streaming manifest. Fetch will fall back to yt-dlp for this link.")
        }

        val preview =
            snap?.optJSONObject("mediaPreviewUrl")?.optString("value").orEmpty()
                .ifBlank { metadata?.optString("thumbnailUrl").orEmpty() }
        val title =
            metadata?.optString("name").orEmpty()
                .ifBlank { metadata?.optString("description").orEmpty() }
                .ifBlank { "Snapchat Spotlight" }
        val postId =
            story.optJSONObject("storyId")?.optString("value").orEmpty()
                .ifBlank { wrapper.optString("id").orEmpty() }
                .ifBlank { mediaUrl.substringBefore('?').substringAfterLast('/') }

        val entry =
            PlaylistEntry(
                type = "video",
                id = postId,
                url = mediaUrl,
                title = title,
                thumbnails = if (preview.startsWith("http")) listOf(Thumbnail(url = preview)) else emptyList(),
            )

        PlaylistResult(
            title = title,
            description = metadata?.optString("description").orEmpty(),
            type = "playlist",
            entries = listOf(entry),
            webpageUrl = url,
            originalUrl = url,
            extractorKey = EXTRACTOR_KEY,
        )
    }

    private fun extractJsonScripts(html: String): List<String> {
        val scriptPattern =
            Regex(
                """<script[^>]*type=["']application/json["'][^>]*>(.*?)</script>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
        return scriptPattern.findAll(html)
            .map { it.groupValues[1] }
            .filter { it.contains("spotlightFeed") || it.contains("spotlightStories") }
            .toList()
    }

    private fun findSpotlightStories(value: Any?): JSONArray? {
        when (value) {
            is JSONObject -> {
                value.optJSONObject("spotlightFeed")?.optJSONArray("spotlightStories")?.let { return it }
                val keys = value.keys()
                while (keys.hasNext()) {
                    findSpotlightStories(value.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (index in 0 until value.length()) {
                    findSpotlightStories(value.opt(index))?.let { return it }
                }
            }
        }
        return null
    }

    fun cancel(taskKey: String) {
        activeCalls.remove(taskKey)?.cancel()
    }

    fun cookieHeader(): String? {
        val cookieFile = runCatching { context.getCookiesFile() }.getOrNull()
        val fromFile =
            cookieFile
                ?.takeIf { it.isFile }
                ?.readLines()
                ?.asSequence()
                ?.filterNot { it.isBlank() || it.startsWith("#") }
                ?.mapNotNull { line ->
                    val fields = line.split('\t')
                    if (fields.size < 7 || !fields[0].contains("snapchat.com", ignoreCase = true)) {
                        null
                    } else {
                        val expiresAt = fields[4].toLongOrNull() ?: 0L
                        if (expiresAt > 0L && expiresAt < System.currentTimeMillis() / 1000L) {
                            null
                        } else {
                            "${fields[5]}=${fields[6]}"
                        }
                    }
                }
                ?.toList()
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString("; ")
        return fromFile?.takeIf { it.isNotBlank() }
            ?: CookieManager.getInstance().getCookie("https://www.snapchat.com")?.takeIf { it.isNotBlank() }
    }

    const val EXTRACTOR_KEY = "SnapchatSpotlightResolver"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 Chrome/121.0.0.0 Mobile Safari/537.36"
}
