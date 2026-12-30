package com.junkfood.seal.util

import android.webkit.CookieManager
import com.junkfood.seal.App.Companion.context
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import com.junkfood.seal.util.FileUtil.getCookiesFile

/**
 * Native resolver for TikTok photo-mode posts.
 *
 * yt-dlp remains the primary video/audio extractor. Photo-mode posts need a separate
 * metadata path because the TikTok page exposes the ordered image set and soundtrack
 * independently of its video extractor.
 */
object TikTokPhotoResolver {
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val client =
        OkHttpClient.Builder()
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val photoUrlPattern =
        Regex("""https?://(?:www\.)?(?:m\.)?tiktok\.com/@[^/]+/photo/(\d+)""", RegexOption.IGNORE_CASE)
    private val shortUrlPattern =
        Regex("""https?://(?:(?:vm|vt)\.tiktok\.com/[A-Za-z0-9_-]+/?|(?:(?:www|m)\.)?tiktok\.com/t/[A-Za-z0-9_-]+/?)""", RegexOption.IGNORE_CASE)
    private val redirectedPostPattern =
        Regex("""/@[^/]+/(?:photo|video)/(\d+)""", RegexOption.IGNORE_CASE)

    fun canHandle(url: String): Boolean =
        photoUrlPattern.containsMatchIn(url) || shortUrlPattern.matches(url.substringBefore('#').substringBefore('?'))

    fun resolve(url: String, taskKey: String = url): Result<PlaylistResult> = runCatching {
        val directPhotoMatch = photoUrlPattern.find(url)
        if (directPhotoMatch == null && !shortUrlPattern.matches(url.substringBefore('#').substringBefore('?'))) {
            throw IOException("This is not a supported TikTok photo or share URL.")
        }
        val requestedUrl =
            directPhotoMatch?.let { match ->
                val postId = match.groupValues[1]
                url.substringBefore('?').replace("/photo/$postId", "/video/$postId")
            } ?: url

        val requestBuilder =
            Request.Builder()
                .url(requestedUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Referer", "https://www.tiktok.com/")

        cookieHeader()?.let { requestBuilder.header("Cookie", it) }

        val call = client.newCall(requestBuilder.build())
        activeCalls[taskKey] = call
        val responseData =
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("TikTok returned HTTP ${response.code}. Open the post in TikTok and confirm it is visible to your account.")
                    }
                    val finalUrl = response.request.url.toString()
                    val finalHost = response.request.url.host.lowercase(Locale.ROOT)
                    if (finalHost != "tiktok.com" && !finalHost.endsWith(".tiktok.com")) {
                        throw IOException("TikTok's share link redirected outside TikTok. Check that the copied link is genuine.")
                    }
                    val body = response.body?.string() ?: throw IOException("TikTok returned an empty page.")
                    finalUrl to body
                }
            } finally {
                activeCalls.remove(taskKey)
            }
        val redirectedPostId =
            redirectedPostPattern.find(java.net.URI(responseData.first).rawPath.orEmpty())
                ?.groupValues?.getOrNull(1)
        val postId =
            directPhotoMatch?.groupValues?.get(1)
                ?: redirectedPostId
                ?: throw IOException("The TikTok share link did not resolve to a recognizable post.")

        val payload = extractHydrationJson(responseData.second)
            ?: throw IOException("TikTok did not include post details in its page. The post may require login or TikTok may have changed its page format.")
        val root = JSONObject(payload)
        val item = findPhotoItem(root)
            ?: throw IOException("The TikTok page did not contain a photo carousel.")
        val imagePost = item.optJSONObject("imagePost")
            ?: throw IOException("TikTok did not return photo details for this post.")
        val images = imagePost.optJSONArray("images") ?: JSONArray()

        val author = item.optJSONObject("author")
        val uploader = author?.optString("nickname").orEmpty()
            .ifBlank { author?.optString("uniqueId").orEmpty() }
        val description = item.optString("desc").orEmpty()
        val title = description.ifBlank { "TikTok photo post $postId" }
        val entries = mutableListOf<PlaylistEntry>()

        for (index in 0 until images.length()) {
            val image = images.optJSONObject(index) ?: continue
            val imageUrl = extractImageUrl(image) ?: continue
            entries +=
                PlaylistEntry(
                    type = "image",
                    id = "${postId}_${index + 1}",
                    url = imageUrl,
                    title = "${title.take(48)} — Photo ${index + 1}",
                    uploader = uploader,
                    thumbnails = listOf(Thumbnail(url = imageUrl)),
                )
        }

        if (entries.isEmpty()) {
            throw IOException("TikTok returned no usable photos for this post.")
        }

        val music = item.optJSONObject("music")
        val audioUrl = extractAudioUrl(music).orEmpty()
        if (audioUrl.startsWith("http")) {
            val track = music?.optString("title").orEmpty().ifBlank { "Background audio" }
            val artist = music?.optString("authorName").orEmpty()
            entries +=
                PlaylistEntry(
                    type = "audio",
                    id = "${postId}_audio",
                    url = audioUrl,
                    title = if (artist.isBlank()) track else "$track — $artist",
                    uploader = artist,
                    thumbnails = emptyList(),
                )
        }

        PlaylistResult(
            uploader = uploader,
            channel = uploader,
            title = title,
            description = description,
            type = "playlist",
            entries = entries,
            webpageUrl = url,
            originalUrl = url,
            extractorKey = EXTRACTOR_KEY,
        )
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
                    if (fields.size < 7 || !fields[0].contains("tiktok.com", ignoreCase = true)) {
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
            ?: CookieManager.getInstance().getCookie("https://www.tiktok.com")?.takeIf { it.isNotBlank() }
    }

    private fun extractHydrationJson(html: String): String? {
        val scriptIds =
            listOf(
                "__UNIVERSAL_DATA_FOR_REHYDRATION__",
                "SIGI_STATE",
            )
        for (id in scriptIds) {
            val pattern =
                Regex(
                    """<script[^>]*id=["']${Regex.escape(id)}["'][^>]*>(.*?)</script>""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                )
            pattern.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun findPhotoItem(value: Any?): JSONObject? {
        when (value) {
            is JSONObject -> {
                val imagePost = value.optJSONObject("imagePost")
                if (imagePost?.optJSONArray("images")?.length()?.let { it > 0 } == true) {
                    return value
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    findPhotoItem(value.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (index in 0 until value.length()) {
                    findPhotoItem(value.opt(index))?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractAudioUrl(music: JSONObject?): String? {
        val playUrl = music?.opt("playUrl")
        if (playUrl is String && playUrl.startsWith("http")) return playUrl
        if (playUrl is JSONObject) {
            val urls = playUrl.optJSONArray("urlList") ?: playUrl.optJSONArray("url_list")
            for (index in (urls?.length() ?: 0) - 1 downTo 0) {
                urls?.optString(index)?.takeIf { it.startsWith("http") }?.let { return it }
            }
            playUrl.optString("url").takeIf { it.startsWith("http") }?.let { return it }
        }
        return null
    }
    private fun extractImageUrl(image: JSONObject): String? {
        val candidates =
            listOf(
                image.optJSONObject("imageURL"),
                image.optJSONObject("displayImage"),
                image.optJSONObject("image_url"),
            )
        for (candidate in candidates) {
            val urls = candidate?.optJSONArray("urlList") ?: candidate?.optJSONArray("url_list")
            if (urls != null) {
                for (index in urls.length() - 1 downTo 0) {
                    urls.optString(index).takeIf { it.startsWith("http") }?.let { return it }
                }
            }
            candidate?.optString("url").orEmpty().takeIf { it.startsWith("http") }?.let { return it }
        }
        return image.optString("url").takeIf { it.startsWith("http") }
    }

    const val EXTRACTOR_KEY = "TikTokPhotoResolver"

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36"
}
