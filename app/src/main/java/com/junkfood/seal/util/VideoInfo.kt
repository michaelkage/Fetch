package com.junkfood.seal.util

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

sealed interface YoutubeDLInfo

@Serializable
data class VideoInfo(
    val id: String = "",
    val title: String = "",
    val formats: List<Format>? = emptyList(),
    //    val thumbnails: List<Thumbnail> = emptyList(),
    val thumbnail: String? = null,
    val description: String? = null,
    val uploader: String? = null,
    @SerialName("uploader_id") val uploaderId: String? = null,
    val subtitles: Map<String, List<SubtitleFormat>> = emptyMap(),
    @SerialName("automatic_captions")
    val automaticCaptions: Map<String, List<SubtitleFormat>> = emptyMap(),
    //    @SerialName("uploader_id") val uploaderId: String? = null,
    //    @SerialName("uploader_url") val uploaderUrl: String? = null,
    //    @SerialName("channel_id") val channelId: Int? = null,
    //    @SerialName("channel_url") val channelUrl: String? = null,
    val duration: Double? = null,
    @SerialName("view_count") val viewCount: Long? = null,
    @SerialName("webpage_url") val webpageUrl: String? = null,
    //    @SerialName("categories") val categories: List<String> = emptyList(),
    val tags: List<String>? = emptyList(),
    @SerialName("live_status") val liveStatus: String? = null,
    //    @SerialName("release_timestamp") val releaseTimestamp: Int? = null,
    @SerialName("comment_count") val commentCount: Int? = null,
    val chapters: List<Chapter>? = null,
    @SerialName("like_count") val likeCount: Int? = null,
    val channel: String? = null,
    //    @SerialName("channel_follower_count") val channelFollowerCount: Int? = null,
    @SerialName("upload_date") val uploadDate: String? = null,
    val availability: String? = null,
    @SerialName("original_url") val originalUrl: String? = null,
    @SerialName("webpage_url_basename") val webpageUrlBasename: String? = null,
    @SerialName("webpage_url_domain") val webpageUrlDomain: String? = null,
    val extractor: String? = null,
    @SerialName("extractor_key") val extractorKey: String = "",
    val playlist: String? = null,
    @SerialName("playlist_index") val playlistIndex: Int? = null,
    @SerialName("display_id") val displayId: String? = null,
    val fulltitle: String? = null,
    @SerialName("duration_string") val durationString: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    val format: String? = null,
    @SerialName("format_id") val formatId: String? = null,
    val ext: String = "",
    val protocol: String? = null,
    @SerialName("format_note") val formatNote: String? = null,
    @SerialName("filesize_approx") val fileSizeApprox: Double? = null,
    @SerialName("filesize") val fileSize: Double? = null,
    val tbr: Double? = null,
    val width: Double? = null,
    val height: Double? = null,
    val resolution: String? = null,
    val fps: Double? = null,
    @SerialName("dynamic_range") val dynamicRange: String? = null,
    val vcodec: String? = null,
    val vbr: Double? = null,
    val acodec: String? = null,
    val abr: Double? = null,
    val asr: Int? = null,
    val epoch: Int? = null,
    @SerialName("requested_downloads") val requestedDownloads: List<RequestedDownload>? = null,
    @SerialName("requested_formats") val requestedFormats: List<Format>? = null,
    val filename: String? = null,
    @SerialName("_type") val type: String? = null,
) : YoutubeDLInfo

@Serializable
data class Format(
    @SerialName("format_id") val formatId: String? = null,
    @SerialName("format_note") val formatNote: String? = null,
    val ext: String? = null,
    @SerialName("acodec") val acodec: String? = null,
    @SerialName("vcodec") val vcodec: String? = null,
    val url: String? = null,
    val width: Double? = null,
    val height: Double? = null,
    val fps: Double? = null,
    @SerialName("audio_ext") val audioExt: String? = null,
    @SerialName("video_ext") val videoExt: String? = null,
    val format: String? = null,
    val resolution: String? = null,
    val vbr: Double? = null,
    val abr: Double? = null,
    val tbr: Double? = null,
    @SerialName("filesize") val fileSize: Double? = null,
    @SerialName("filesize_approx") val fileSizeApprox: Double? = null,
) {
    fun isAudioOnly(): Boolean = vcodec == null || vcodec == "none"

    fun isVideoOnly(): Boolean = acodec == null || acodec == "none"

    fun containsVideo(): Boolean =
        (!vcodec.isNullOrBlank() && !vcodec.equals("none", ignoreCase = true)) ||
            (!videoExt.isNullOrBlank() && !videoExt.equals("none", ignoreCase = true))

    fun containsAudio(): Boolean =
        (!acodec.isNullOrBlank() && !acodec.equals("none", ignoreCase = true)) ||
            (!audioExt.isNullOrBlank() && !audioExt.equals("none", ignoreCase = true))
}

@Serializable
data class VideoClip(val start: Int = 0, val end: Int = 0) {
    constructor(
        range: ClosedFloatingPointRange<Float>
    ) : this(range.start.roundToInt(), range.endInclusive.roundToInt())
}

@Serializable
data class Chapter(
    val title: String? = null,
    @SerialName("start_time") val startTime: Double? = null,
    @SerialName("end_time") val endTime: Double? = null,
)

@Serializable
data class RequestedDownload(
    @SerialName("requested_formats") val requestedFormats: List<Format>? = emptyList(),
    @SerialName("format_id") val formatId: String? = null,
    @SerialName("format_note") val formatNote: String? = null,
    val ext: String? = null,
    @SerialName("acodec") val acodec: String? = null,
    @SerialName("vcodec") val vcodec: String? = null,
    val url: String? = null,
    val width: Double? = null,
    val height: Double? = null,
    val fps: Double? = null,
    @SerialName("audio_ext") val audioExt: String? = null,
    @SerialName("video_ext") val videoExt: String? = null,
    val format: String? = null,
    val resolution: String? = null,
    val vbr: Double? = null,
    val abr: Double? = null,
    val tbr: Double? = null,
    @SerialName("filesize") val fileSize: Double? = null,
    @SerialName("filesize_approx") val fileSizeApprox: Double? = null,
    val filename: String? = null,
) {
    fun toFormat(): Format =
        Format(
            formatId = formatId,
            formatNote = formatNote,
            ext = ext,
            acodec = acodec,
            vcodec = vcodec,
            url = url,
            width = width,
            height = height,
            fps = fps,
            audioExt = audioExt,
            videoExt = videoExt,
            format = format,
            resolution = resolution,
            vbr = vbr,
            abr = abr,
            tbr = tbr,
            fileSize = fileSize,
            fileSizeApprox = fileSizeApprox,
        )
}

@Serializable
data class PlaylistResult(
    val uploader: String? = null,
    val availability: String? = null,
    val channel: String? = null,
    val title: String? = null,
    val description: String? = null,
    @SerialName("_type") val type: String? = null,
    val entries: List<PlaylistEntry>? = emptyList(),
    @SerialName("webpage_url") val webpageUrl: String? = null,
    @SerialName("original_url") val originalUrl: String? = null,
    @SerialName("extractor_key") val extractorKey: String? = null,
) : YoutubeDLInfo

@Serializable
data class Thumbnail(val url: String, val height: Double = .0, val width: Double = .0)


/** One direct stream exposed by a social post or playlist entry. URLs are never used as UI labels. */
data class PlaylistMediaCandidate(
    val url: String,
    val mediaKind: String,
    val extension: String?,
    val formatId: String?,
    val hasAudio: Boolean,
    val hasVideo: Boolean,
    val width: Double?,
    val height: Double?,
    val bitrateKbps: Double?,
    val fileSizeBytes: Double? = null,
    val formatNote: String? = null,
)

@Serializable
data class PlaylistEntry(
    @SerialName("_type") val type: String? = null,
    @SerialName("ie_key") val ieKey: String? = null,
    @SerialName("extractor_key") val extractorKey: String? = null,
    val id: String? = null,
    val url: String? = null,
    @SerialName("webpage_url") val webpageUrl: String? = null,
    val title: String? = null,
    val duration: Double? = .0,
    val uploader: String? = null,
    val channel: String? = null,
    val thumbnail: String? = null,
    val thumbnails: List<Thumbnail>? = emptyList(),
    @SerialName("media_type") val mediaType: String? = null,
    val ext: String? = null,
    @SerialName("format_id") val formatId: String? = null,
    @SerialName("format_note") val formatNote: String? = null,
    val width: Double? = null,
    val height: Double? = null,
    val tbr: Double? = null,
    @SerialName("filesize_approx") val fileSizeApprox: Double? = null,
    @SerialName("requested_formats") val requestedFormats: List<Format>? = null,
    @SerialName("requested_downloads") val requestedDownloads: List<RequestedDownload>? = null,
    @SerialName("vcodec") val videoCodec: String? = null,
    @SerialName("acodec") val audioCodec: String? = null,
    val formats: List<Format>? = null,
    @SerialName("audio_ext") val audioExt: String? = null,
    @SerialName("video_ext") val videoExt: String? = null,
) {
    fun hasSoundtrack(): Boolean =
        (!audioCodec.isNullOrBlank() && !audioCodec.equals("none", ignoreCase = true)) ||
            (!audioExt.isNullOrBlank() && !audioExt.equals("none", ignoreCase = true)) ||
            formats.orEmpty().any(Format::containsAudio)

    fun mediaKind(): String =
        when {
            mediaType.equals("image", ignoreCase = true) ||
                mediaType.equals("photo", ignoreCase = true) ||
                type.equals("image", ignoreCase = true) ||
                type.equals("photo", ignoreCase = true) ||
                ext?.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "heic") -> "Photo"
            mediaType.equals("audio", ignoreCase = true) ||
                type.equals("audio", ignoreCase = true) -> "Audio"
            mediaType.equals("video", ignoreCase = true) ||
                type.equals("video", ignoreCase = true) -> "Video"
            (!videoCodec.isNullOrBlank() && !videoCodec.equals("none", ignoreCase = true)) ||
                (!videoExt.isNullOrBlank() && !videoExt.equals("none", ignoreCase = true)) ||
                formats.orEmpty().any(Format::containsVideo) -> "Video"
            hasSoundtrack() -> "Audio"
            duration != null && duration > 0 -> "Video"
            else -> "Media"
        }

    fun mediaLabel(): String {
        val details = mutableListOf<String>()
        if (mediaKind() in setOf("Video", "Photo") && hasSoundtrack()) {
            details += "soundtrack"
        }
        val candidates = mediaCandidates()
        if (mediaKind() == "Video") {
            candidates.filter { it.hasVideo }
                .maxByOrNull { (it.height ?: 0.0) * 10000 + (it.bitrateKbps ?: 0.0) }
                ?.height?.takeIf { it > 0 }
                ?.let { details += "${it.toInt()}p" }
        }
        if (candidates.size > 1) details += "${candidates.size} direct streams"
        return (listOf(mediaKind()) + details).joinToString(" · ")
    }

    fun mediaCandidates(): List<PlaylistMediaCandidate> = buildList {
        fun addCandidate(
            candidateUrl: String?,
            kind: String,
            extension: String?,
            formatId: String?,
            hasAudio: Boolean,
            hasVideo: Boolean,
            width: Double?,
            height: Double?,
            bitrateKbps: Double?,
            fileSizeBytes: Double? = null,
            formatNote: String? = null,
        ) {
            val value = candidateUrl?.trim().orEmpty()
            if (!value.startsWith("https://", ignoreCase = true) &&
                !value.startsWith("http://", ignoreCase = true)
            ) return
            val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return
            val scheme = uri.scheme?.lowercase()
            if (uri.host.isNullOrBlank() || uri.userInfo != null || (scheme != "http" && scheme != "https")) return
            add(
                PlaylistMediaCandidate(
                    url = value,
                    mediaKind = kind,
                    extension = extension?.takeIf { it.isNotBlank() && !it.equals("none", true) },
                    formatId = formatId,
                    hasAudio = hasAudio,
                    hasVideo = hasVideo,
                    width = width,
                    height = height,
                    bitrateKbps = bitrateKbps,
                    fileSizeBytes = fileSizeBytes,
                    formatNote = formatNote,
                )
            )
        }

        val directKind = mediaKind()
        val directExtension = ext ?: videoExt ?: audioExt
        val directUrlIsMedia =
            directKind == "Photo" || directKind == "Audio" ||
                (directKind == "Video" && !directExtension.isNullOrBlank() && !directExtension.equals("none", true))
        if (directUrlIsMedia) {
            addCandidate(
                url,
                directKind,
                directExtension,
                formatId,
                hasAudio = hasSoundtrack() || directKind == "Audio",
                hasVideo = directKind == "Video",
                width = width,
                height = height,
                bitrateKbps = tbr,
                fileSizeBytes = fileSizeApprox,
                formatNote = formatNote,
            )
        }

        val discoveredFormats =
            formats.orEmpty() +
                requestedFormats.orEmpty() +
                requestedDownloads.orEmpty().flatMap { requested ->
                    listOf(requested.toFormat()) + requested.requestedFormats.orEmpty()
                }
        discoveredFormats.forEach { format ->
            val hasVideo = format.containsVideo()
            val hasAudio = format.containsAudio()
            val kind = when {
                hasVideo -> "Video"
                hasAudio -> "Audio"
                else -> "Media"
            }
            addCandidate(
                format.url,
                kind,
                format.ext ?: format.videoExt ?: format.audioExt,
                format.formatId,
                hasAudio,
                hasVideo,
                format.width,
                format.height,
                format.tbr ?: format.vbr ?: format.abr,
                format.fileSize ?: format.fileSizeApprox,
                format.formatNote,
            )
        }
    }.groupBy { it.url }.values.map { duplicates ->
        val best = duplicates.maxByOrNull { candidate ->
            listOf(
                candidate.extension,
                candidate.formatId,
                candidate.width,
                candidate.height,
                candidate.bitrateKbps,
                candidate.fileSizeBytes,
                candidate.formatNote,
            ).count { it != null } + (if (candidate.hasAudio) 1 else 0) + (if (candidate.hasVideo) 1 else 0)
        } ?: duplicates.first()
        best.copy(
            hasAudio = duplicates.any { it.hasAudio },
            hasVideo = duplicates.any { it.hasVideo },
            extension = best.extension ?: duplicates.firstNotNullOfOrNull { it.extension },
            formatId = best.formatId ?: duplicates.firstNotNullOfOrNull { it.formatId },
            width = best.width ?: duplicates.firstNotNullOfOrNull { it.width },
            height = best.height ?: duplicates.firstNotNullOfOrNull { it.height },
            bitrateKbps = best.bitrateKbps ?: duplicates.firstNotNullOfOrNull { it.bitrateKbps },
            fileSizeBytes = best.fileSizeBytes ?: duplicates.firstNotNullOfOrNull { it.fileSizeBytes },
            formatNote = best.formatNote ?: duplicates.firstNotNullOfOrNull { it.formatNote },
        )
    }

    fun thumbnailUrl(): String =
        thumbnails
            ?.asSequence()
            ?.filter { it.url.startsWith("https://") || it.url.startsWith("http://") }
            ?.maxByOrNull { it.width * it.height }
            ?.url
            ?: thumbnail.orEmpty()
}

@Serializable
data class SubtitleFormat(
    val ext: String,
    val url: String,
    val name: String? = null,
    val protocol: String? = null,
)
