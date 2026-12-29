package com.junkfood.seal.util

import java.net.URI
import java.util.Locale

/**
 * Classifies source hosts without restricting yt-dlp's broader extractor catalogue.
 *
 * This is routing metadata, not an allow-list: unknown hosts still go to yt-dlp's generic
 * extractor. Known social platforms can opt into additional collection-aware inspection.
 */
object MediaPlatformRouter {
    enum class Platform {
        YOUTUBE,
        TIKTOK,
        SNAPCHAT,
        INSTAGRAM,
        FACEBOOK,
        PINTEREST,
        OTHER,
    }

    fun identify(url: String): Platform {
        val host =
            runCatching { URI(url.trim()).host?.trimEnd('.')?.lowercase(Locale.ROOT) }
                .getOrNull()
                ?: return Platform.OTHER

        return when {
            host == "youtube.com" ||
                host.endsWith(".youtube.com") ||
                host == "youtu.be" ||
                host == "youtube-nocookie.com" ||
                host.endsWith(".youtube-nocookie.com") -> Platform.YOUTUBE

            host == "tiktok.com" || host.endsWith(".tiktok.com") -> Platform.TIKTOK

            host == "snapchat.com" ||
                host.endsWith(".snapchat.com") ||
                host == "snap.com" ||
                host.endsWith(".snap.com") -> Platform.SNAPCHAT

            host == "instagram.com" || host.endsWith(".instagram.com") -> Platform.INSTAGRAM

            host == "facebook.com" ||
                host.endsWith(".facebook.com") ||
                host == "fb.watch" -> Platform.FACEBOOK

            host == "pinterest.com" ||
                host.endsWith(".pinterest.com") ||
                host == "pin.it" -> Platform.PINTEREST

            else -> Platform.OTHER
        }
    }

    fun shouldInspectCollections(url: String): Boolean =
        identify(url) in setOf(Platform.INSTAGRAM, Platform.FACEBOOK, Platform.PINTEREST)
}
