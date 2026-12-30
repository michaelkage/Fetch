package com.junkfood.seal.util

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OPEN_READONLY
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import okhttp3.Request
import okhttp3.OkHttpClient
import okhttp3.Call
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.io.IOException
import java.io.File
import java.io.RandomAccessFile
import android.webkit.MimeTypeMap
import androidx.annotation.CheckResult
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.audioDownloadDir
import com.junkfood.seal.App.Companion.context
import com.junkfood.seal.App.Companion.videoDownloadDir
import com.junkfood.seal.Downloader
import com.junkfood.seal.Downloader.onProcessEnded
import com.junkfood.seal.Downloader.onProcessStarted
import com.junkfood.seal.Downloader.onTaskEnded
import com.junkfood.seal.Downloader.onTaskError
import com.junkfood.seal.Downloader.onTaskStarted
import com.junkfood.seal.Downloader.toNotificationId
import com.junkfood.seal.R
import com.junkfood.seal.database.objects.CommandTemplate
import com.junkfood.seal.database.objects.DownloadedVideoInfo
import com.junkfood.seal.ui.page.settings.network.Cookie
import com.junkfood.seal.util.FileUtil.getArchiveFile
import com.junkfood.seal.util.FileUtil.getConfigFile
import com.junkfood.seal.util.FileUtil.getCookiesFile
import com.junkfood.seal.util.FileUtil.getExternalTempDir
import com.junkfood.seal.util.FileUtil.getFileName
import com.junkfood.seal.util.FileUtil.getSdcardTempDir
import com.junkfood.seal.util.FileUtil.moveFilesToSdcard
import com.junkfood.seal.util.PreferenceUtil.COOKIE_HEADER
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateBoolean
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import java.security.MessageDigest

object DownloadUtil {

    object CookieScheme {
        const val NAME = "name"
        const val VALUE = "value"
        const val SECURE = "is_secure"
        const val EXPIRY = "expires_utc"
        const val HOST = "host_key"
        const val PATH = "path"
    }

    private val jsonFormat = Json { ignoreUnknownKeys = true }

    private const val TAG = "DownloadUtil"

    private val extractorUpdateMutex = Mutex()
    private val directMediaCalls = ConcurrentHashMap<String, Call>()
    // Bound simultaneous native transfers so large carousels do not exhaust sockets or memory.
    private val directMediaSemaphore = Semaphore(4)
    private val directMediaClient =
        OkHttpClient.Builder().callTimeout(30, TimeUnit.MINUTES).build()

    @Volatile private var lastExtractorUpdateAttemptAt = 0L

    /**
     * Retries an extraction/download once after refreshing yt-dlp when the failure looks like
     * an outdated extractor. Network, authentication and content-availability errors are not
     * treated as extractor failures.
     */
    suspend fun <T> withExtractorRecovery(operation: () -> Result<T>): Result<T> {
        val firstAttempt = operation()
        val failure = firstAttempt.exceptionOrNull() ?: return firstAttempt
        // Never refresh yt-dlp for a problem that an update cannot fix: access restrictions,
        // expired sessions, rate limits, missing posts, or ordinary network failures.
        if (failure.isAccessOrTransportFailure() || !failure.isLikelyExtractorFailure()) {
            return firstAttempt
        }

        return try {
            extractorUpdateMutex.lock()
            try {
                val now = System.currentTimeMillis()
                // Coalesce concurrent failures so three queued tasks do not all update yt-dlp.
                if (now - lastExtractorUpdateAttemptAt >= 5 * 60 * 1000L) {
                    lastExtractorUpdateAttemptAt = now
                    UpdateUtil.updateYtDlp()
                }
            } finally {
                extractorUpdateMutex.unlock()
            }
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (updateFailure: Throwable) {
            Log.w(TAG, "Extractor refresh failed; preserving the original failure", updateFailure)
            firstAttempt
        }
    }

    fun userFacingError(throwable: Throwable, sourceUrl: String? = null): String {
        val message =
            generateSequence(throwable) { it.cause }
                .mapNotNull { it.message }
                .joinToString(" ")
                .lowercase(Locale.ROOT)

        val authenticationFailure =
            listOf(
                "login",
                "sign in",
                "authentication",
                "cookies",
                "private video",
                "private post",
                "http 401",
                "http 403",
                "unauthorized",
                "forbidden",
                "checkpoint_required",
                "login_required",
                "challenge_required",
                "consent required",
                "not authorized",
            ).any(message::contains)

        if (authenticationFailure) {
            val source = sourceUrl.orEmpty().lowercase(Locale.ROOT)
            val platform =
                when {
                    "instagram.com" in source -> "Instagram"
                    "facebook.com" in source || "fb.watch" in source -> "Facebook"
                    "pinterest.com" in source || "pin.it" in source -> "Pinterest"
                    "tiktok.com" in source -> "TikTok"
                    "snapchat.com" in source -> "Snapchat"
                    "youtube.com" in source || "youtu.be" in source -> "YouTube / Google"
                    else -> null
                }
            val loginHost =
                when (platform) {
                    "Instagram" -> "instagram.com"
                    "Facebook" -> "facebook.com"
                    "Pinterest" -> "pinterest.com"
                    "TikTok" -> "tiktok.com"
                    "Snapchat" -> "snapchat.com"
                    "YouTube / Google" -> "accounts.google.com"
                    else -> null
                }
            val sourceHint =
                if (platform != null) "$platform login may need refreshing."
                else "The source may require a refreshed login."
            val loginInstruction =
                loginHost?.let { "Sign in to $it in the opened page." }
                    ?: "Sign in to the affected site in the opened page."
            return "$sourceHint Open Fetch → Settings → Cookies → Generate new cookies. $loginInstruction Return to Fetch and retry. Cookie presence alone cannot confirm that a session is still valid."
        }

        return when {
            listOf("media download was interrupted", "download interrupted").any(message::contains) ->
                "Download interrupted. Fetch kept the partial file so it can resume when you retry."
            listOf("checksum", "digest", "resume range", "byte range").any(message::contains) ->
                "Fetch could not verify the downloaded file or its saved partial data. Damaged partial data was discarded; try the download again."
            listOf("geo-restricted", "not available in your country", "country")
                .any(message::contains) -> context.getString(R.string.download_error_region)
            listOf("timed out", "timeout", "connection reset", "network is unreachable", "unable to download webpage", "http 429", "too many requests", "rate limit")
                .any(message::contains) -> context.getString(R.string.download_error_network)
            listOf("unsupported url", "no suitable extractor", "not a valid url", "unable to extract", "extractor error", "next.js data", "challenge solving")
                .any(message::contains) -> context.getString(R.string.download_error_unsupported)
            listOf("no formats found", "requested format is not available", "no video formats")
                .any(message::contains) -> context.getString(R.string.download_error_no_media)
            else -> context.getString(R.string.download_error_recovery)
        }
    }

    fun cancelDirectMedia(taskId: String) {
        directMediaCalls.remove(taskId)?.cancel()
    }

    suspend fun downloadDirectMedia(
        url: String,
        title: String,
        mediaType: String,
        taskId: String,
        referer: String = "https://www.tiktok.com/",
        progressCallback: ((Float, Long, String) -> Unit)? = null,
    ): Result<List<String>> =
        withContext(Dispatchers.IO) {
            directMediaSemaphore.withPermit {
            try {
                val directory =
                    when (mediaType) {
                        "audio" -> File(audioDownloadDir)
                        "image" -> File(videoDownloadDir, "Photos")
                        else -> File(videoDownloadDir)
                    }
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IOException("Fetch could not create the download folder.")
                }

                // A SHA-256 identity avoids collisions from String.hashCode() and keeps
                // partials isolated by task and source URL across process restarts.
                val identity =
                    MessageDigest.getInstance("SHA-256")
                        .digest(url.substringBefore("?").substringBefore("#").toByteArray())
                        .take(12)
                        .joinToString("") { "%02x".format(it) }
                val temporary = File(directory, ".fetch_$identity.part")
                val validatorFile = File(directory, ".fetch_$identity.validator")
                val legacySuffix = taskId.hashCode().toString().replace("-", "")
                val legacyPartial = File(directory, ".fetch_$legacySuffix.part")
                if (!temporary.exists() && legacyPartial.isFile) {
                    legacyPartial.renameTo(temporary)
                }
                val urlExtension = MimeTypeMap.getFileExtensionFromUrl(url.substringBefore("?"))
                val fallbackExtension =
                    when (mediaType) {
                        "audio" -> "m4a"
                        "video" -> "mp4"
                        else -> "jpg"
                    }
                val extension =
                    urlExtension.lowercase(Locale.ROOT)
                        .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) }
                        ?: fallbackExtension
                val safeTitle =
                    title.replace(Regex("[^A-Za-z0-9._ -]"), "_")
                        .trim()
                        .take(72)
                        .ifBlank {
                            when (mediaType) {
                                "audio" -> "Audio"
                                "video" -> "Video"
                                else -> "Photo"
                            }
                        }
                val target = File(directory, safeTitle + "_" + identity + "." + extension)
                val legacyTarget = File(directory, safeTitle + "_" + legacySuffix + "." + extension)
                val completedTarget =
                    directory.listFiles()
                        ?.firstOrNull {
                            it.isFile &&
                                it.length() > 0L &&
                                it.nameWithoutExtension.endsWith("_$identity")
                        }
                        ?: legacyTarget.takeIf { it.isFile && it.length() > 0L }
                if (completedTarget != null) {
                    temporary.delete()
                    validatorFile.delete()
                    legacyPartial.delete()
                    return@withContext Result.success(listOf(completedTarget.absolutePath))
                }

                val cookies =
                    if (referer.contains("snapchat.com", ignoreCase = true)) {
                        SnapchatSpotlightResolver.cookieHeader()
                    } else {
                        TikTokPhotoResolver.cookieHeader()
                    }

                var lastFailure: Throwable? = null
                var completedPath: String? = null
                for (attempt in 0..2) {
                    var offset = temporary.takeIf { it.isFile }?.length() ?: 0L
                    val requestBuilder =
                        Request.Builder()
                            .url(url)
                            .header(
                                "User-Agent",
                                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 Chrome/121.0.0.0 Mobile Safari/537.36",
                            )
                            .header("Referer", referer)
                    if (offset > 0L) {
                        requestBuilder.header("Range", "bytes=$offset-")
                        ResumeValidatorStore.read(validatorFile)?.ifRangeValue()?.let {
                            requestBuilder.header("If-Range", it)
                        }
                    }
                    cookies?.let { requestBuilder.header("Cookie", it) }

                    val call = directMediaClient.newCall(requestBuilder.build())
                    directMediaCalls[taskId] = call
                    try {
                        var restartFromZero = false
                        call.execute().use { response ->
                            if (response.code == 206 && offset == 0L) {
                                // A partial response without a Range request is not a complete file.
                                temporary.delete()
                                validatorFile.delete()
                                restartFromZero = true
                            } else if (response.code == 416 && offset > 0L) {
                                // The partial is stale or no longer matches the remote object.
                                temporary.delete()
                                validatorFile.delete()
                                restartFromZero = true
                            } else if (!response.isSuccessful) {
                                throw IOException("Media server returned HTTP " + response.code + ".")
                            } else {
                                val append = offset > 0L && response.code == 206
                                val savedValidator = ResumeValidatorStore.read(validatorFile)
                                val responseValidator = ResumeValidatorStore.fromHeaders(
                                    response.header("ETag"),
                                    response.header("Last-Modified"),
                                )
                                if (append && savedValidator != null &&
                                    !savedValidator.matches(
                                        response.header("ETag"),
                                        response.header("Last-Modified"),
                                    )
                                ) {
                                    temporary.delete()
                                    validatorFile.delete()
                                    restartFromZero = true
                                } else if (!append) {
                                    ResumeValidatorStore.write(validatorFile, responseValidator)
                                }
                                var expectedTotalBytes: Long? = null
                                var expectedSegmentBytes: Long? = null
                                if (append && !restartFromZero) {
                                    val range =
                                        MediaDownloadIntegrity.parseContentRange(
                                            response.header("Content-Range")
                                        )
                                    if (range == null || !range.matchesResumeOffset(offset)) {
                                        throw InvalidMediaRangeException("The media server returned an invalid resume range.")
                                    } else {
                                        expectedTotalBytes = range.total
                                        expectedSegmentBytes = range.length
                                    }
                                }
                                if (!restartFromZero) {
                                    if (!append) offset = 0L
                                    val body =
                                        response.body
                                            ?: throw IOException("Media server returned an empty file.")
                                    val mimeExtension =
                                        MimeTypeMap.getSingleton()
                                            .getExtensionFromMimeType(body.contentType()?.toString())
                                    val actualExtension =
                                        mimeExtension
                                            ?.lowercase(Locale.ROOT)
                                            ?.takeIf { it.matches(Regex("[a-z0-9]{2,5}")) }
                                            ?: extension
                                    val finalTarget =
                                        if (actualExtension == extension) target
                                        else File(directory, safeTitle + "_" + identity + "." + actualExtension)
                                    if (finalTarget.isFile && finalTarget.length() > 0L) {
                                        temporary.delete()
                                        completedPath = finalTarget.absolutePath
                                    } else {
                                        val responseLength = body.contentLength()
                                        if (expectedSegmentBytes != null &&
                                            !MediaDownloadIntegrity.isReportedBodyLengthConsistent(
                                                responseLength,
                                                expectedSegmentBytes,
                                            )
                                        ) {
                                            throw InvalidMediaRangeException("The media server returned an inconsistent partial response.")
                                        }
                                        val totalBytes =
                                            expectedTotalBytes
                                                ?: responseLength.takeIf { it >= 0L }?.plus(offset)
                                                ?: -1L
                                        val startedAt = System.nanoTime()
                                        var downloadedBytes = offset
                                        var transferredThisRun = 0L
                                        RandomAccessFile(temporary, "rw").use { output ->
                                            if (append) output.seek(offset) else output.setLength(0L)
                                            try {
                                                body.byteStream().use { input ->
                                                    val buffer = ByteArray(64 * 1024)
                                                    while (true) {
                                                        val count = input.read(buffer)
                                                        if (count < 0) break
                                                        output.write(buffer, 0, count)
                                                        downloadedBytes += count
                                                        transferredThisRun += count
                                                        val elapsedSeconds =
                                                            ((System.nanoTime() - startedAt) / 1_000_000_000.0)
                                                                .coerceAtLeast(0.001)
                                                        val speed = transferredThisRun / elapsedSeconds
                                                        val percent =
                                                            if (totalBytes > 0L) downloadedBytes * 100f / totalBytes
                                                            else -1f
                                                        val speedText =
                                                            if (speed >= 1024 * 1024) {
                                                                String.format(Locale.US, "%.1f MB/s", speed / (1024 * 1024))
                                                            } else {
                                                                String.format(Locale.US, "%.0f KB/s", speed / 1024)
                                                            }
                                                        val progressText =
                                                            if (totalBytes > 0L) percent.toInt().toString() + "% · " + speedText
                                                            else (downloadedBytes / 1024).toString() + " KB · " + speedText
                                                        progressCallback?.invoke(percent, downloadedBytes, progressText)
                                                    }
                                                }
                                            } finally {
                                                output.fd.sync()
                                            }
                                        }
                                        if (expectedSegmentBytes != null &&
                                            transferredThisRun != expectedSegmentBytes
                                        ) {
                                            throw InvalidMediaRangeException("The media server sent a body that does not match its resume range.")
                                        }
                                        val completedBytes = temporary.length()
                                        if (!MediaDownloadIntegrity.isComplete(
                                                completedBytes,
                                                totalBytes.takeIf { it > 0L },
                                            )
                                        ) {
                                            val diagnostic =
                                                MediaDownloadIntegrity.inspectPartial(
                                                    completedBytes,
                                                    totalBytes.takeIf { it > 0L },
                                                )
                                            if (diagnostic.state == PartialDownloadState.EMPTY) {
                                                throw IOException("The downloaded file was empty.")
                                            }
                                            throw IOException("The media download was interrupted. ${diagnostic.message} Fetch kept the partial file so it can resume.")
                                        }
                                        if (!append) {
                                            when (
                                                MediaDownloadIntegrity.verifyFileDigest(
                                                    temporary,
                                                    response.header("Content-Digest"),
                                                    response.header("Digest"),
                                                    response.header("Content-MD5"),
                                                )
                                            ) {
                                                DigestVerification.MISMATCH ->
                                                    throw InvalidMediaRangeException("The downloaded media failed the server's checksum. Fetch discarded the damaged copy and will retry.")
                                                DigestVerification.MALFORMED ->
                                                    throw InvalidMediaRangeException("The media server supplied an invalid checksum. Fetch discarded the unverified copy.")
                                                else -> Unit
                                            }
                                        }
                                        if (finalTarget.exists() && !finalTarget.delete()) {
                                            throw IOException("Fetch could not replace an existing file.")
                                        }
                                        if (!temporary.renameTo(finalTarget)) {
                                            temporary.copyTo(finalTarget, overwrite = true)
                                            temporary.delete()
                                        }
                                        FileUtil.scanDownloadDirectoryToMediaLibrary(directory.absolutePath)
                                        completedPath = finalTarget.absolutePath
                                        validatorFile.delete()
                                    }
                                }
                            }
                        }
                        if (restartFromZero) {
                            if (attempt == 2) {
                                throw IOException("The media server rejected the saved partial file. Try the download again.")
                            }
                            continue
                        }
                        if (completedPath != null) break
                    } catch (failure: Throwable) {
                        if (failure is CancellationException || call.isCanceled()) {
                            throw CancellationException("The media download was cancelled.")
                        }
                        if (failure is InvalidMediaRangeException) {
                            temporary.delete()
                            validatorFile.delete()
                            if (attempt == 2) throw failure
                            Thread.sleep(500L * (attempt + 1))
                            continue
                        }
                        lastFailure = failure
                        val message = failure.message.orEmpty()
                        val retryable =
                            failure is IOException &&
                                !listOf("HTTP 400", "HTTP 401", "HTTP 403", "HTTP 404", "HTTP 405", "HTTP 410")
                                    .any(message::contains)
                        if (!retryable || attempt == 2) throw failure
                        // Keep the partial file. The next request resumes at its exact length.
                        Thread.sleep(500L * (attempt + 1))
                    } finally {
                        directMediaCalls.remove(taskId, call)
                    }
                }
                completedPath?.let { Result.success(listOf(it)) }
                    ?: Result.failure(lastFailure ?: IOException("The media download did not finish."))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                Result.failure(throwable)
            } finally {
                directMediaCalls.remove(taskId)
            }
            }
        }

    private fun Throwable.isAccessOrTransportFailure(): Boolean {
        val message = generateSequence(this) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        return listOf(
            "http error 401",
            "http error 403",
            "http error 404",
            "http error 429",
            "unauthorized",
            "forbidden",
            "too many requests",
            "rate limit",
            "login required",
            "sign in",
            "private video",
            "private post",
            "cookies",
            "timed out",
            "timeout",
            "connection reset",
            "network is unreachable",
            "unknownhostexception",
            "unable to resolve host",
        ).any(message::contains)
    }

    private fun Throwable.isLikelyExtractorFailure(): Boolean {
        val message = generateSequence(this) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        return listOf(
            "unsupported url",
            "no suitable extractor",
            "unable to extract",
            "failed to extract",
            "extractor error",
            "signature extraction",
            "nsig extraction",
            "challenge solving",
            "please report this issue",
        ).any(message::contains)
    }

    const val BASENAME = "%(title).200B"

    const val EXTENSION = ".%(ext)s"

    private const val ID = "[%(id)s]"

    private const val CLIP_TIMESTAMP = "%(section_start)d-%(section_end)d"

    const val OUTPUT_TEMPLATE_DEFAULT = BASENAME + EXTENSION

    const val OUTPUT_TEMPLATE_ID = "$BASENAME $ID$EXTENSION"

    private const val OUTPUT_TEMPLATE_CLIPS = "$BASENAME [$CLIP_TIMESTAMP]$EXTENSION"

    private const val OUTPUT_TEMPLATE_CHAPTERS =
        "chapter:$BASENAME/%(section_number)d - %(section_title).200B$EXTENSION"

    private const val OUTPUT_TEMPLATE_SPLIT = "$BASENAME/$OUTPUT_TEMPLATE_DEFAULT"

    private const val PLAYLIST_TITLE_SUBDIRECTORY_PREFIX = "%(playlist)s/"

    private const val CROP_ARTWORK_COMMAND =
        """--ppa "ffmpeg: -c:v mjpeg -vf crop=\"'if(gt(ih,iw),iw,ih)':'if(gt(iw,ih),ih,iw)'\"""""

    private fun String.isDeepSocialCollectionUrl(): Boolean {
        val source = lowercase(Locale.ROOT)
        return listOf("instagram.com", "facebook.com", "pinterest.com").any(source::contains)
    }

    @CheckResult
    fun getPlaylistOrVideoInfo(
        playlistURL: String,
        downloadPreferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
        taskKey: String? = null,
    ): Result<YoutubeDLInfo> =
        YoutubeDL.runCatching {
            ToastUtil.makeToastSuspend(context.getString(R.string.fetching_playlist_info))
            val request = YoutubeDLRequest(playlistURL)
            with(request) {
                // Social collections need full entry metadata: flat mode drops the
                // per-item codec, thumbnail and media-type details used by Fetch's picker.
                if (!playlistURL.isDeepSocialCollectionUrl()) {
                    addOption("--flat-playlist")
                }
                addOption("--dump-single-json")
                addOption("-o", BASENAME)
                addOption("--retries", "3")
                addOption("--extractor-retries", "3")
                addOption("--fragment-retries", "10")
                addOption("--file-access-retries", "3")
                addOption("--socket-timeout", "15")
                downloadPreferences.run {
                    if (extractAudio) {
                        addOption("-x")
                    }
                    applyFormatSorter(this, toFormatSorter())
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                }
            }
            execute(request, taskKey ?: playlistURL).out.run {
                val playlistInfo = jsonFormat.decodeFromString<PlaylistResult>(this)
                if (playlistInfo.type != "playlist") {
                    jsonFormat.decodeFromString<VideoInfo>(this)
                } else playlistInfo
            }
        }

    @CheckResult
    private fun getVideoInfo(
        request: YoutubeDLRequest,
        taskKey: String? = null,
    ): Result<VideoInfo> =
        request.runCatching {
            val response: YoutubeDLResponse =
                YoutubeDL.getInstance().execute(request, taskKey, null)
            jsonFormat.decodeFromString(response.out)
        }

    @CheckResult
    fun fetchVideoInfoFromUrl(
        url: String,
        playlistIndex: Int? = null,
        taskKey: String? = null,
        preferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
    ): Result<VideoInfo> {
        with(preferences) {
            val request =
                YoutubeDLRequest(url).apply {
                    addOption("-o", BASENAME)
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    if (extractAudio) {
                        addOption("-x")
                    }
                    applyFormatSorter(this@with, toFormatSorter())
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    /*            if (debug) {
                        addOption("-v")
                    }*/
                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    if (playlistIndex != null) {
                        addOption("--playlist-items", playlistIndex)
                        addOption("--dump-json")
                    } else {
                        addOption("--dump-single-json")
                    }
                    addOption("--retries", "3")
                    addOption("--extractor-retries", "3")
                    addOption("--fragment-retries", "10")
                    addOption("--file-access-retries", "3")
                    addOption("--no-playlist")
                    addOption("--socket-timeout", "15")
                }
            return getVideoInfo(request, taskKey)
        }
    }

    @Serializable
    data class DownloadPreferences(
        val extractAudio: Boolean,
        val createThumbnail: Boolean,
        val downloadPlaylist: Boolean,
        val subdirectoryExtractor: Boolean,
        val subdirectoryPlaylistTitle: Boolean,
        val commandDirectory: String,
        val downloadSubtitle: Boolean,
        val embedSubtitle: Boolean,
        val keepSubtitle: Boolean,
        val subtitleLanguage: String,
        val autoSubtitle: Boolean,
        val autoTranslatedSubtitles: Boolean,
        val convertSubtitle: Int,
        val concurrentFragments: Int,
        val sponsorBlock: Boolean,
        val sponsorBlockCategory: String,
        val cookies: Boolean,
        val aria2c: Boolean,
        val useCustomAudioPreset: Boolean,
        val audioFormat: Int,
        val audioQuality: Int,
        val convertAudio: Boolean,
        val formatSorting: Boolean,
        val sortingFields: String,
        val audioConvertFormat: Int,
        val videoFormat: Int,
        val formatIdString: String,
        val videoResolution: Int,
        val privateMode: Boolean,
        val rateLimit: Boolean,
        val maxDownloadRate: String,
        val privateDirectory: Boolean,
        val cropArtwork: Boolean,
        val sdcard: Boolean,
        val sdcardUri: String,
        val embedThumbnail: Boolean,
        val videoClips: List<VideoClip>,
        val splitByChapter: Boolean,
        val debug: Boolean,
        val proxy: Boolean,
        val proxyUrl: String,
        val newTitle: String,
        val userAgentString: String,
        val outputTemplate: String,
        val useDownloadArchive: Boolean,
        val embedMetadata: Boolean,
        val restrictFilenames: Boolean,
        val supportAv1HardwareDecoding: Boolean,
        val forceIpv4: Boolean,
        val mergeAudioStream: Boolean,
        val mergeToMkv: Boolean,
    ) {
        companion object {
            val EMPTY =
                DownloadPreferences(
                    extractAudio = false,
                    createThumbnail = false,
                    downloadPlaylist = false,
                    subdirectoryExtractor = false,
                    subdirectoryPlaylistTitle = false,
                    commandDirectory = "",
                    downloadSubtitle = false,
                    embedSubtitle = false,
                    keepSubtitle = false,
                    subtitleLanguage = "",
                    autoSubtitle = false,
                    autoTranslatedSubtitles = false,
                    convertSubtitle = 0,
                    concurrentFragments = 0,
                    sponsorBlock = false,
                    sponsorBlockCategory = "",
                    cookies = false,
                    aria2c = false,
                    audioFormat = 0,
                    audioQuality = 0,
                    convertAudio = false,
                    formatSorting = false,
                    sortingFields = "",
                    audioConvertFormat = 0,
                    videoFormat = 0,
                    formatIdString = "",
                    videoResolution = 0,
                    privateMode = false,
                    rateLimit = false,
                    maxDownloadRate = "",
                    privateDirectory = false,
                    cropArtwork = false,
                    sdcard = false,
                    sdcardUri = "",
                    embedThumbnail = false,
                    videoClips = emptyList(),
                    splitByChapter = false,
                    debug = false,
                    proxy = false,
                    proxyUrl = "",
                    newTitle = "",
                    userAgentString = "",
                    outputTemplate = "",
                    useDownloadArchive = false,
                    embedMetadata = false,
                    restrictFilenames = false,
                    supportAv1HardwareDecoding = false,
                    forceIpv4 = false,
                    mergeAudioStream = false,
                    mergeToMkv = false,
                    useCustomAudioPreset = false,
                )

            fun createFromPreferences(): DownloadPreferences {
                val downloadSubtitle = SUBTITLE.getBoolean()
                val embedSubtitle = EMBED_SUBTITLE.getBoolean()
                return DownloadPreferences(
                    extractAudio = EXTRACT_AUDIO.getBoolean(),
                    createThumbnail = THUMBNAIL.getBoolean(),
                    downloadPlaylist = PLAYLIST.getBoolean(),
                    subdirectoryExtractor = SUBDIRECTORY_EXTRACTOR.getBoolean(),
                    subdirectoryPlaylistTitle = SUBDIRECTORY_PLAYLIST_TITLE.getBoolean(),
                    commandDirectory = COMMAND_DIRECTORY.getString(),
                    downloadSubtitle = downloadSubtitle,
                    embedSubtitle = embedSubtitle,
                    keepSubtitle = KEEP_SUBTITLE_FILES.getBoolean(),
                    subtitleLanguage = SUBTITLE_LANGUAGE.getString(),
                    autoSubtitle = AUTO_SUBTITLE.getBoolean(),
                    autoTranslatedSubtitles = AUTO_TRANSLATED_SUBTITLES.getBoolean(),
                    convertSubtitle = CONVERT_SUBTITLE.getInt(),
                    concurrentFragments = CONCURRENT.getInt(),
                    sponsorBlock = SPONSORBLOCK.getBoolean(),
                    sponsorBlockCategory = PreferenceUtil.getSponsorBlockCategories(),
                    cookies = COOKIES.getBoolean(),
                    aria2c = ARIA2C.getBoolean(),
                    useCustomAudioPreset = USE_CUSTOM_AUDIO_PRESET.getBoolean(),
                    audioFormat = AUDIO_FORMAT.getInt(),
                    audioQuality = AUDIO_QUALITY.getInt(),
                    convertAudio = AUDIO_CONVERT.getBoolean(),
                    formatSorting = FORMAT_SORTING.getBoolean(),
                    sortingFields = SORTING_FIELDS.getString(),
                    audioConvertFormat = PreferenceUtil.getAudioConvertFormat(),
                    videoFormat = PreferenceUtil.getVideoFormat(),
                    formatIdString = "",
                    videoResolution = PreferenceUtil.getVideoResolution(),
                    privateMode = PRIVATE_MODE.getBoolean(),
                    rateLimit = RATE_LIMIT.getBoolean(),
                    maxDownloadRate = PreferenceUtil.getMaxDownloadRate(),
                    privateDirectory = PRIVATE_DIRECTORY.getBoolean(),
                    cropArtwork = CROP_ARTWORK.getBoolean(),
                    sdcard = SDCARD_DOWNLOAD.getBoolean(),
                    sdcardUri = SDCARD_URI.getString(),
                    embedThumbnail = EMBED_THUMBNAIL.getBoolean(),
                    videoClips = emptyList(),
                    splitByChapter = false,
                    debug = DEBUG.getBoolean(),
                    proxy = PROXY.getBoolean(),
                    proxyUrl = PROXY_URL.getString(),
                    newTitle = "",
                    userAgentString =
                        USER_AGENT_STRING.run { if (USER_AGENT.getBoolean()) getString() else "" },
                    outputTemplate = OUTPUT_TEMPLATE.getString(),
                    useDownloadArchive = DOWNLOAD_ARCHIVE.getBoolean(),
                    embedMetadata = EMBED_METADATA.getBoolean(),
                    restrictFilenames = RESTRICT_FILENAMES.getBoolean(),
                    supportAv1HardwareDecoding = checkIfAv1HardwareAccelerated(),
                    forceIpv4 = FORCE_IPV4.getBoolean(),
                    mergeAudioStream = false,
                    mergeToMkv =
                        (downloadSubtitle && embedSubtitle) || MERGE_OUTPUT_MKV.getBoolean(),
                )
            }
        }
    }

    private fun YoutubeDLRequest.enableCookies(userAgentString: String): YoutubeDLRequest =
        this.addOption("--cookies", context.getCookiesFile().absolutePath).apply {
            if (userAgentString.isNotEmpty()) {
                addOption("--add-header", "User-Agent:$userAgentString")
            }
        }

    private fun YoutubeDLRequest.enableProxy(proxyUrl: String): YoutubeDLRequest =
        this.addOption("--proxy", proxyUrl)

    private fun YoutubeDLRequest.useDownloadArchive(): YoutubeDLRequest =
        this.addOption("--download-archive", context.getArchiveFile().absolutePath)

    @CheckResult
    fun getCookieListFromDatabase(): Result<List<Cookie>> = runCatching {
        CookieManager.getInstance().run {
            if (!hasCookies()) throw Exception("There is no cookies in the database!")
            flush()
        }
        SQLiteDatabase.openDatabase(
                context.dataDir.resolve("app_webview/Default/Cookies").absolutePath,
                null,
                OPEN_READONLY,
            )
            .run {
                val projection =
                    arrayOf(
                        CookieScheme.HOST,
                        CookieScheme.EXPIRY,
                        CookieScheme.PATH,
                        CookieScheme.NAME,
                        CookieScheme.VALUE,
                        CookieScheme.SECURE,
                    )
                val cookieList = mutableListOf<Cookie>()
                query("cookies", projection, null, null, null, null, null).run {
                    while (moveToNext()) {
                        val rawExpiry = getLong(getColumnIndexOrThrow(CookieScheme.EXPIRY))
                        // Chromium stores expires_utc as microseconds since 1601-01-01,
                        // while Netscape cookie files expect Unix seconds. Session cookies are 0.
                        val expiry =
                            if (rawExpiry <= 0L) 0L
                            else if (rawExpiry > 10_000_000_000L) {
                                (rawExpiry / 1_000_000L) - 11_644_473_600L
                            } else rawExpiry
                        val name = getString(getColumnIndexOrThrow(CookieScheme.NAME))
                        val value = getString(getColumnIndexOrThrow(CookieScheme.VALUE))
                        val path = getString(getColumnIndexOrThrow(CookieScheme.PATH))
                        val secure = getLong(getColumnIndexOrThrow(CookieScheme.SECURE)) == 1L
                        val hostKey =
                            getString(getColumnIndexOrThrow(CookieScheme.HOST))
                                ?.trim()
                                .orEmpty()
                        // WebView can retain malformed/empty cookie rows after a site clears
                        // or replaces a session. Do not let one bad row abort every export.
                        if (hostKey.isBlank()) continue

                        val host = if (hostKey.startsWith('.')) hostKey else ".$hostKey"
                        cookieList.add(
                            Cookie(
                                domain = host,
                                name = name,
                                value = value,
                                path = path,
                                secure = secure,
                                expiry = expiry,
                            )
                        )
                    }
                    close()
                }
                close()
                cookieList
            }
    }

    fun List<Cookie>.toCookiesFileContent(): String {
        val now = System.currentTimeMillis() / 1000L
        return asSequence()
            .filter { it.expiry == 0L || it.expiry > now }
            .fold(StringBuilder(COOKIE_HEADER)) { acc, cookie ->
                acc.append(cookie.toNetscapeCookieString()).append("\n")
            }
            .toString()
    }

    fun getCookiesContentFromDatabase(): Result<String> =
        getCookieListFromDatabase().mapCatching { it.toCookiesFileContent() }

    private fun YoutubeDLRequest.enableAria2c(): YoutubeDLRequest =
        this.addOption("--downloader", "libaria2c.so")

    private fun YoutubeDLRequest.addOptionsForVideoDownloads(
        downloadPreferences: DownloadPreferences
    ): YoutubeDLRequest =
        this.apply {
            downloadPreferences.run {
                addOption("--add-metadata")
                addOption("--no-embed-info-json")
                if (formatIdString.isNotEmpty()) {
                    addOption("-f", formatIdString)
                    if (mergeAudioStream) {
                        addOption("--audio-multistreams")
                    }
                } else {
                    applyFormatSorter(this, toFormatSorter())
                }
                if (downloadSubtitle) {
                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    subtitleLanguage
                        .takeIf { it.isNotEmpty() }
                        ?.let { addOption("--sub-langs", it) }
                    if (embedSubtitle) {
                        addOption("--embed-subs")
                        if (keepSubtitle) {
                            addOption("--write-subs")
                        }
                    } else {
                        addOption("--write-subs")
                    }
                    when (convertSubtitle) {
                        CONVERT_ASS -> addOption("--convert-subs", "ass")
                        CONVERT_SRT -> addOption("--convert-subs", "srt")
                        CONVERT_VTT -> addOption("--convert-subs", "vtt")
                        CONVERT_LRC -> addOption("--convert-subs", "lrc")
                        else -> {}
                    }
                }
                if (mergeToMkv) {
                    addOption("--remux-video", "mkv")
                    addOption("--merge-output-format", "mkv")
                }
                if (embedThumbnail) {
                    addOption("--embed-thumbnail")
                }
                if (videoClips.isEmpty()) addOption("--embed-chapters")
            }
        }

    @CheckResult
    private fun DownloadPreferences.toAudioFormatSorter(): String =
        this.run {
            if (!useCustomAudioPreset) return@run ""
            val format =
                when (audioFormat) {
                    M4A -> "acodec:aac"
                    OPUS -> "acodec:opus"
                    else -> ""
                }
            val quality =
                when (audioQuality) {
                    HIGH -> "abr~192"
                    MEDIUM -> "abr~128"
                    LOW -> "abr~64"
                    else -> ""
                }
            return@run connectWithDelimiter(format, quality, delimiter = ",")
        }

    @CheckResult
    private fun DownloadPreferences.toVideoFormatSorter(): String =
        this.run {
            val format =
                when (videoFormat) {
                    FORMAT_COMPATIBILITY -> "proto,vcodec:h264,ext"
                    FORMAT_QUALITY ->
                        if (supportAv1HardwareDecoding) {
                            "vcodec:av01"
                        } else {
                            "vcodec:vp9.2"
                        }

                    else -> ""
                }
            val res =
                when (videoResolution) {
                    1 -> "res:2160"
                    2 -> "res:1440"
                    3 -> "res:1080"
                    4 -> "res:720"
                    5 -> "res:480"
                    6 -> "res:360"
                    7 -> "+res"
                    else -> ""
                }
            val sorter = if (videoFormat == FORMAT_COMPATIBILITY) {
                connectWithDelimiter(format, res, delimiter = ",")
            } else {
                connectWithDelimiter(res, format, delimiter = ",")
            }
            return@run sorter
        }

    private fun YoutubeDLRequest.applyFormatSorter(
        preferences: DownloadPreferences,
        sorter: String,
    ) =
        preferences.run {
            if (formatSorting && sortingFields.isNotEmpty()) addOption("-S", sortingFields)
            else if (sorter.isNotEmpty()) addOption("-S", sorter) else {}
        }

    @CheckResult
    fun DownloadPreferences.toFormatSorter(): String =
        connectWithDelimiter(
            this.toVideoFormatSorter(),
            this.toAudioFormatSorter(),
            delimiter = ",",
        )

    private fun YoutubeDLRequest.addOptionsForAudioDownloads(
        id: String,
        preferences: DownloadPreferences,
        playlistUrl: String,
    ): YoutubeDLRequest =
        this.apply {
            with(preferences) {
                addOption("-x")
                if (downloadSubtitle) {
                    addOption("--write-subs")

                    if (autoSubtitle) {
                        addOption("--write-auto-subs")
                        if (!autoTranslatedSubtitles) {
                            addOption("--extractor-args", "youtube:skip=translated_subs")
                        }
                    }
                    subtitleLanguage
                        .takeIf { it.isNotEmpty() }
                        ?.let { addOption("--sub-langs", it) }
                    when (convertSubtitle) {
                        CONVERT_ASS -> addOption("--convert-subs", "ass")
                        CONVERT_SRT -> addOption("--convert-subs", "srt")
                        CONVERT_VTT -> addOption("--convert-subs", "vtt")
                        CONVERT_LRC -> addOption("--convert-subs", "lrc")
                        else -> {}
                    }
                }
                if (formatIdString.isNotEmpty()) {
                    addOption("-f", formatIdString)
                    if (mergeAudioStream) {
                        addOption("--audio-multistreams")
                    }
                } else if (convertAudio) {
                    when (audioConvertFormat) {
                        CONVERT_MP3 -> {
                            addOption("--audio-format", "mp3")
                        }

                        CONVERT_M4A -> {
                            addOption("--audio-format", "m4a")
                        }
                    }
                } else {
                    applyFormatSorter(preferences, toAudioFormatSorter())
                }

                if (embedMetadata) {
                    addOption("--embed-metadata")
                    addOption("--embed-thumbnail")
                    addOption("--convert-thumbnails", "jpg")

                    if (cropArtwork) {
                        val configFile = context.getConfigFile(id)
                        FileUtil.writeContentToFile(CROP_ARTWORK_COMMAND, configFile)
                        addOption("--config", configFile.absolutePath)
                    }
                }
                addOption("--parse-metadata", "%(release_year,upload_date)s:%(meta_date)s")

                if (playlistUrl.isNotEmpty()) {
                    addOption("--parse-metadata", "%(album,playlist,title)s:%(meta_album)s")
                    addOption("--parse-metadata", "%(track_number,playlist_index)d:%(meta_track)s")
                } else {
                    addOption("--parse-metadata", "%(album,title)s:%(meta_album)s")
                }
            }
        }

    private fun insertInfoIntoDownloadHistory(
        videoInfo: VideoInfo,
        filePaths: List<String>,
    ): List<String> =
        filePaths.onEach {
            DatabaseUtil.insertInfo(videoInfo.toDownloadedVideoInfo(videoPath = it))
        }

    private fun VideoInfo.toDownloadedVideoInfo(
        id: Int = 0,
        videoPath: String,
    ): DownloadedVideoInfo =
        this.run {
            DownloadedVideoInfo(
                id = id,
                videoTitle = title,
                videoAuthor = uploader ?: channel ?: uploaderId.toString(),
                videoUrl = webpageUrl ?: originalUrl.toString(),
                thumbnailUrl = thumbnail.toHttpsUrl(),
                videoPath = videoPath,
                extractor = extractorKey,
            )
        }

    private fun insertSplitChapterIntoHistory(videoInfo: VideoInfo, filePaths: List<String>) =
        filePaths.onEach {
            DatabaseUtil.insertInfo(
                videoInfo.toDownloadedVideoInfo(videoPath = it).copy(videoTitle = it.getFileName())
            )
        }

    @CheckResult
    fun downloadVideo(
        videoInfo: VideoInfo? = null,
        playlistUrl: String = "",
        playlistItem: Int = 0,
        taskId: String,
        downloadPreferences: DownloadPreferences,
        progressCallback: ((Float, Long, String) -> Unit)?,
    ): Result<List<String>> {
        if (videoInfo == null)
            return Result.failure(Throwable(context.getString(R.string.fetch_info_error_msg)))

        with(downloadPreferences) {
            val url =
                playlistUrl.ifEmpty {
                    videoInfo.originalUrl
                        ?: videoInfo.webpageUrl
                        ?: return Result.failure(
                            Throwable(context.getString(R.string.fetch_info_error_msg))
                        )
                }
            val request = YoutubeDLRequest(url)
            val pathBuilder = StringBuilder()
            val outputBuilder = StringBuilder()

            request
                .apply {
                    addOption("--no-mtime")
                    // Keep partial media and fragments when a transfer is interrupted.
                    addOption("--continue")
                    addOption("--retries", "5")
                    addOption("--extractor-retries", "3")
                    addOption("--fragment-retries", "20")
                    addOption("--file-access-retries", "5")
                    addOption("--socket-timeout", "20")
                    //                addOption("-v")
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    if (proxy) {
                        enableProxy(proxyUrl)
                    }
                    if (forceIpv4) {
                        addOption("-4")
                    }
                    if (debug) {
                        addOption("-v")
                    }
                    if (useDownloadArchive) {
                        val archiveFile = context.getArchiveFile()
                        val archiveEntry = "${videoInfo.extractor} ${videoInfo.id}"
                        val alreadyDownloaded =
                            archiveFile.takeIf { it.isFile }
                                ?.useLines { lines -> lines.any { it.trim() == archiveEntry } }
                                ?: false
                        if (alreadyDownloaded) {
                            return Result.failure(
                                YoutubeDLException(
                                    context.getString(R.string.download_archive_error)
                                )
                            )
                        } else {
                            useDownloadArchive()
                        }
                    }

                    if (rateLimit && maxDownloadRate.isNumberInRange(1, 1000000)) {
                        addOption("-r", "${maxDownloadRate}K")
                    }

                    if (playlistItem != 0 && downloadPlaylist) {
                        addOption("--playlist-items", playlistItem)
                        if (subdirectoryPlaylistTitle && !videoInfo.playlist.isNullOrEmpty()) {
                            outputBuilder.append(PLAYLIST_TITLE_SUBDIRECTORY_PREFIX)
                        }
                        //                    addOption("--compat-options",
                        // "no-youtube-unavailable-videos")
                    } else {
                        addOption("--no-playlist")
                    }

                    if (aria2c) {
                        enableAria2c()
                    } else if (concurrentFragments > 1) {
                        addOption("--concurrent-fragments", concurrentFragments)
                    }

                    if (extractAudio || (videoInfo.vcodec == "none")) {
                        if (privateDirectory) pathBuilder.append(App.privateDownloadDir)
                        else pathBuilder.append(audioDownloadDir)
                        addOptionsForAudioDownloads(
                            id = videoInfo.id,
                            preferences = downloadPreferences,
                            playlistUrl = playlistUrl,
                        )
                    } else {
                        if (privateDirectory) pathBuilder.append(App.privateDownloadDir)
                        else pathBuilder.append(videoDownloadDir)
                        addOptionsForVideoDownloads(downloadPreferences)
                    }
                    if (sponsorBlock) {
                        addOption("--sponsorblock-remove", sponsorBlockCategory)
                    }

                    if (createThumbnail) {
                        addOption("--write-thumbnail")
                        addOption("--convert-thumbnails", "png")
                    }
                    if (subdirectoryExtractor) {
                        pathBuilder.append("/${videoInfo.extractorKey}")
                    }

                    if (sdcard) {
                        addOption("-P", context.getSdcardTempDir(videoInfo.id).absolutePath)
                    } else {
                        addOption("-P", pathBuilder.toString())
                    }

                    videoClips.forEach {
                        addOption(
                            "--download-sections",
                            "*%d-%d".format(locale = Locale.US, it.start, it.end),
                        )
                    }
                    if (newTitle.isNotEmpty()) {
                        addCommands(listOf("--replace-in-metadata", "title", ".+", newTitle))
                    }
                    if (Build.VERSION.SDK_INT > 23 && !sdcard)
                        addOption("-P", "temp:" + getExternalTempDir())

                    if (splitByChapter) {
                        addOption("-o", OUTPUT_TEMPLATE_CHAPTERS)
                        addOption("--split-chapters")
                    }

                    val output =
                        if (splitByChapter) {
                            OUTPUT_TEMPLATE_SPLIT
                        } else if (videoClips.isEmpty()) {
                            outputTemplate
                        } else {
                            OUTPUT_TEMPLATE_CLIPS
                        }

                    addOption("-o", outputBuilder.append(output).toString())

                    for (s in request.buildCommand()) Log.d(TAG, s)
                }
                .runCatching {
                    YoutubeDL.getInstance()
                        .execute(request = this, processId = taskId, callback = progressCallback)
                }
                .onFailure { th ->
                    return if (
                        sponsorBlock &&
                            th.message?.contains("Unable to communicate with SponsorBlock API") ==
                                true
                    ) {
                        th.printStackTrace()
                        onFinishDownloading(
                            preferences = this,
                            videoInfo = videoInfo,
                            downloadPath = pathBuilder.toString(),
                            sdcardUri = sdcardUri,
                        )
                    } else Result.failure(th)
                }
            return onFinishDownloading(
                preferences = this,
                videoInfo = videoInfo,
                downloadPath = pathBuilder.toString(),
                sdcardUri = sdcardUri,
            )
        }
    }

    private fun onFinishDownloading(
        preferences: DownloadPreferences,
        videoInfo: VideoInfo,
        downloadPath: String,
        sdcardUri: String,
    ): Result<List<String>> =
        preferences.run {
            val fileName =
                preferences.newTitle.ifEmpty {
                    videoInfo.filename
                        ?: videoInfo.requestedDownloads?.firstOrNull()?.filename
                        ?: videoInfo.title
                }

            Log.d(TAG, "onFinishDownloading: $fileName")
            if (sdcard) {
                moveFilesToSdcard(
                        sdcardUri = sdcardUri,
                        tempPath = context.getSdcardTempDir(videoInfo.id),
                    )
                    .onSuccess {
                        if (privateMode) {
                            return Result.success(emptyList())
                        } else if (splitByChapter) {
                            insertSplitChapterIntoHistory(videoInfo, it)
                        } else {
                            insertInfoIntoDownloadHistory(videoInfo, it)
                        }
                    }
            } else {
                FileUtil.scanFileToMediaLibraryPostDownload(
                        title = fileName,
                        downloadDir = downloadPath,
                    )
                    .run {
                        if (privateMode) Result.success(emptyList())
                        else
                            Result.success(
                                if (splitByChapter) {
                                    insertSplitChapterIntoHistory(videoInfo, this)
                                } else {
                                    insertInfoIntoDownloadHistory(videoInfo, this)
                                }
                            )
                    }
            }
        }

    @CheckResult
    fun executeCustomCommandTask(
        urlString: String,
        taskId: String,
        template: CommandTemplate,
        preferences: DownloadPreferences,
        progressCallback: ((Float, Long, String) -> Unit),
    ): Result<YoutubeDLResponse> {
        val urlList = urlString.split(Regex("[\n ]")).filter { it.isNotBlank() }

        val request =
            with(preferences) {
                YoutubeDLRequest(urlList).apply {
                    commandDirectory.takeIf { it.isNotEmpty() }?.let { addOption("-P", it) }
                    addOption("--newline")
                    if (aria2c) {
                        enableAria2c()
                    }
                    if (useDownloadArchive) {
                        useDownloadArchive()
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    addOption(
                        "--config-locations",
                        FileUtil.writeContentToFile(template.template, context.getConfigFile())
                            .absolutePath,
                    )
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                }
            }

        return runCatching {
            YoutubeDL.getInstance()
                .execute(request = request, processId = taskId, callback = progressCallback)
        }
    }

    suspend fun executeCommandInBackground(
        url: String,
        template: CommandTemplate = PreferenceUtil.getTemplate(),
        downloadPreferences: DownloadPreferences = DownloadPreferences.createFromPreferences(),
    ) {
        downloadPreferences.run {
            val taskId = Downloader.makeKey(url = url, templateName = template.name)
            val notificationId = taskId.toNotificationId()
            val urlList = url.split(Regex("[\n ]")).filter { it.isNotBlank() }

            ToastUtil.makeToastSuspend(context.getString(R.string.start_execute))
            val request =
                YoutubeDLRequest(urlList).apply {
                    commandDirectory.takeIf { it.isNotEmpty() }?.let { addOption("-P", it) }
                    addOption("--newline")
                    if (aria2c) {
                        enableAria2c()
                    }
                    if (useDownloadArchive) {
                        useDownloadArchive()
                    }
                    if (restrictFilenames) {
                        addOption("--restrict-filenames")
                    }
                    addOption(
                        "--config-locations",
                        FileUtil.writeContentToFile(template.template, context.getConfigFile())
                            .absolutePath,
                    )
                    if (cookies) {
                        enableCookies(userAgentString)
                    }
                }

            onProcessStarted()
            withContext(Dispatchers.Main) { onTaskStarted(template, url) }
            runCatching {
                    val response =
                        YoutubeDL.getInstance().execute(request = request, processId = taskId) {
                            progress,
                            _,
                            text ->
                            NotificationUtil.makeNotificationForCustomCommand(
                                notificationId = notificationId,
                                taskId = taskId,
                                progress = progress.toInt(),
                                templateName = template.name,
                                taskUrl = url,
                                text = text,
                            )
                            Downloader.updateTaskOutput(
                                template = template,
                                url = url,
                                line = text,
                                progress = progress,
                            )
                        }
                    onTaskEnded(template, url, response.out + "\n" + response.err)
                }
                .onFailure {
                    it.printStackTrace()
                    if (it is YoutubeDL.CanceledException) return@onFailure
                    it.message.run {
                        if (isNullOrEmpty()) onTaskEnded(template, url)
                        else onTaskError(this, template, url)
                    }
                }
            onProcessEnded()
        }
    }

    private fun checkIfAv1HardwareAccelerated(): Boolean {
        if (PreferenceUtil.containsKey(AV1_HARDWARE_ACCELERATED)) {
            return AV1_HARDWARE_ACCELERATED.getBoolean()
        } else {
            val res =
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    false
                } else {
                    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                        info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) } &&
                            info.isHardwareAccelerated
                    }
                }
            AV1_HARDWARE_ACCELERATED.updateBoolean(res)
            return res
        }
    }
}
