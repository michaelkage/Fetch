package com.junkfood.seal.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.context
import com.junkfood.seal.R
import com.junkfood.seal.util.FileUtil.getFileProvider
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.updateLong
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.regex.Pattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

object UpdateUtil {

    private const val OWNER = "michaelkage"
    private const val REPO = "Fetch"
    private const val ARM64 = "arm64-v8a"
    private const val ARM32 = "armeabi-v7a"
    private const val X86 = "x86"
    private const val X64 = "x86_64"
    private const val TAG = "UpdateUtil"

    private val client = OkHttpClient()
    private val requestForLatestRelease =
        Request.Builder()
            .url("https://api.github.com/repos/${OWNER}/${REPO}/releases/latest")
            .build()

    private val requestForReleases =
        Request.Builder().url("https://api.github.com/repos/${OWNER}/${REPO}/releases").build()

    private const val ytdlpNightlyBuildRelease =
        "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"

    private val jsonFormat = Json { ignoreUnknownKeys = true }

    suspend fun updateYtDlp(): YoutubeDL.UpdateStatus? =
        withContext(Dispatchers.IO) {
            val channel =
                when (YT_DLP_UPDATE_CHANNEL.getInt()) {
                    YT_DLP_NIGHTLY -> YoutubeDL.UpdateChannel.NIGHTLY
                    else -> YoutubeDL.UpdateChannel.STABLE
                }

            YoutubeDL.getInstance()
                .updateYoutubeDL(appContext = context, updateChannel = channel)
                .also {
                    if (it == YoutubeDL.UpdateStatus.DONE) {
                        YoutubeDL.getInstance().version(context)?.let {
                            PreferenceUtil.encodeString(YT_DLP_VERSION, it)
                        }
                    }
                    val now = System.currentTimeMillis()
                    YT_DLP_UPDATE_TIME.updateLong(now)
                }
        }

    private fun getLatestRelease(): Release =
        client.newCall(requestForReleases).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub release lookup failed with HTTP ${response.code}.")
            }
            val body = response.body ?: throw IOException("GitHub returned an empty release list.")
            val releaseList = jsonFormat.decodeFromString<List<Release>>(body.string())
            val stable = UPDATE_CHANNEL.getInt() == STABLE
            releaseList
                .asSequence()
                .filterNot { it.draft == true }
                .filter { !stable || (it.preRelease != true && it.versionLabel.toVersion() is Version.Stable) }
                .maxByOrNull { it.versionLabel.toVersion() }
                ?: throw IOException("No compatible Fetch release is available.")
        }

    fun checkForUpdate(context: Context = App.context): Release? {
        val currentVersion = context.getCurrentVersion()
        val latestRelease = getLatestRelease()
        val latestVersion = latestRelease.versionLabel.toVersion()
        return if (currentVersion < latestVersion) latestRelease else null
    }

    private fun Context.getCurrentVersion(): Version =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager
                .getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                .versionName
                .toVersion()
        } else {
            packageManager.getPackageInfo(packageName, 0).versionName.toVersion()
        }

    private fun Context.getLatestApk(): File {
        val directory = getExternalFilesDir("apk") ?: filesDir.resolve("apk")
        if (!directory.exists()) directory.mkdirs()
        return File(directory, "latest.apk")
    }

    private fun Context.getPartialApk(): File = File(getLatestApk().parentFile, "latest.apk.part")

    private fun Context.getPartialApkValidator(): File =
        File(getPartialApk().parentFile, "latest.apk.part.validator")

    fun installLatestApk(context: Context = App.context) =
        context.run {
            runCatching {
                    val apk = getLatestApk()
                    if (!apk.isFile || apk.length() == 0L) {
                        throw IOException("The update file is missing. Download the update again.")
                    }
                    verifyApk(this, apk)
                    val contentUri = FileProvider.getUriForFile(this, getFileProvider(), apk)
                    val intent =
                        Intent(Intent.ACTION_VIEW).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            setDataAndType(contentUri, "application/vnd.android.package-archive")
                        }
                    startActivity(intent)
                }
                .onFailure { throwable ->
                    Log.e(TAG, "Unable to open downloaded update", throwable)
                    ToastUtil.makeToast(R.string.app_update_failed)
                }
        }

    suspend fun deleteOutdatedApk(context: Context = App.context) =
        withContext(Dispatchers.IO) {
            val apkFile = context.getLatestApk()
            if (apkFile.exists()) {
                val valid = runCatching { verifyApk(context, apkFile) }.isSuccess
                if (!valid || apkFile.length() == 0L) apkFile.delete()
            }
            context.getPartialApk().takeIf { it.exists() && it.length() == 0L }?.delete()
        }

    suspend fun downloadApk(
        context: Context = App.context,
        release: Release,
    ): Flow<DownloadStatus> =
        withContext(Dispatchers.IO) {
            val asset = selectApkAsset(release)
            val target = context.getLatestApk()
            val partial = context.getPartialApk()
            val validatorFile = context.getPartialApkValidator()

            if (target.isFile && runCatching { verifyApk(context, target) }.isSuccess) {
                val installedVersion = target.versionName(context).toVersion()
                if (installedVersion >= release.versionLabel.toVersion()) {
                    return@withContext flow { emit(DownloadStatus.Finished(target)) }
                }
            } else {
                target.delete()
            }

            flow {
                val url = asset.browserDownloadUrl
                    ?: throw IOException("The release APK has no download URL.")
                var downloadedSuccessfully = false
                var lastFailure: Throwable? = null

                for (attempt in 0..2) {
                    var offset = partial.takeIf { it.isFile }?.length() ?: 0L
                    if (asset.size != null && offset >= asset.size.toLong()) {
                        partial.delete()
                        offset = 0L
                    }
                    val requestBuilder = Request.Builder().url(url)
                    if (offset > 0L) {
                        requestBuilder.header("Range", "bytes=$offset-")
                        ResumeValidatorStore.read(validatorFile)?.ifRangeValue()?.let {
                            requestBuilder.header("If-Range", it)
                        }
                    }

                    try {
                        client.newCall(requestBuilder.build()).execute().use { response ->
                            if (response.code == 206 && offset == 0L) {
                                partial.delete()
                                validatorFile.delete()
                                throw IOException("GitHub returned partial APK content without a resume request.")
                            }
                            if (response.code == 416 && offset > 0L) {
                                partial.delete()
                                validatorFile.delete()
                                throw IOException("The saved APK fragment is no longer valid; restarting the download.")
                            }
                            if (!response.isSuccessful) {
                                throw IOException("GitHub returned HTTP " + response.code + " while downloading Fetch.")
                            }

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
                                partial.delete()
                                validatorFile.delete()
                                throw IOException("GitHub's APK changed during download; restarting safely.")
                            } else if (!append) {
                                ResumeValidatorStore.write(validatorFile, responseValidator)
                            }
                            var expectedTotalBytes: Long? = null
                            var expectedSegmentBytes: Long? = null
                            if (append) {
                                val range =
                                    MediaDownloadIntegrity.parseContentRange(
                                        response.header("Content-Range")
                                    )
                                if (range == null || !range.matchesResumeOffset(offset)) {
                                    throw InvalidMediaRangeException("GitHub returned an invalid APK resume range.")
                                }
                                expectedTotalBytes = range.total
                                expectedSegmentBytes = range.length
                            }
                            if (!append) offset = 0L

                            val body = response.body
                                ?: throw IOException("GitHub returned an empty APK.")
                            val responseLength = body.contentLength()
                            if (expectedSegmentBytes != null &&
                                responseLength >= 0L &&
                                responseLength != expectedSegmentBytes
                            ) {
                                throw InvalidMediaRangeException("GitHub returned an APK body length that does not match its resume range.")
                            }
                            val totalBytes =
                                expectedTotalBytes
                                    ?: responseLength.takeIf { it >= 0L }?.plus(offset)
                                    ?: -1L
                            emit(DownloadStatus.Progress(0))

                            RandomAccessFile(partial, "rw").use { output ->
                                if (!append) output.setLength(0L) else output.seek(offset)
                                var downloaded = offset
                                var transferredThisRun = 0L
                                try {
                                    body.byteStream().use { input ->
                                        val buffer = ByteArray(64 * 1024)
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            output.write(buffer, 0, count)
                                            downloaded += count
                                            transferredThisRun += count
                                            val percent =
                                                if (totalBytes > 0L) {
                                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                                } else 0
                                            emit(DownloadStatus.Progress(percent))
                                        }
                                    }
                                } finally {
                                    output.fd.sync()
                                }
                                if (expectedSegmentBytes != null &&
                                    transferredThisRun != expectedSegmentBytes
                                ) {
                                    throw InvalidMediaRangeException("GitHub sent fewer or more APK bytes than its resume range declared.")
                                }
                                if (totalBytes > 0L && downloaded != totalBytes) {
                                    throw IOException("The APK download was incomplete. Fetch kept the partial file so it can resume.")
                                }
                            }
                        }

                        if (asset.size != null && asset.size > 0 && partial.length() != asset.size.toLong()) {
                            throw IOException("The downloaded APK size does not match GitHub's release asset.")
                        }
                        downloadedSuccessfully = true
                        break
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        if (failure is InvalidMediaRangeException) {
                            partial.delete()
                            if (attempt == 2) throw failure
                            delay(500L * (attempt + 1))
                            continue
                        }
                        val message = failure.message.orEmpty()
                        val retryable =
                            failure is IOException &&
                                !listOf(
                                    "HTTP 400",
                                    "HTTP 401",
                                    "HTTP 403",
                                    "HTTP 404",
                                    "HTTP 405",
                                    "HTTP 410",
                                    "partial APK content without a resume request",
                                ).any(message::contains)
                        if (!retryable || attempt == 2) throw failure
                        lastFailure = failure
                        delay(500L * (attempt + 1))
                    }
                }

                if (!downloadedSuccessfully) {
                    throw lastFailure ?: IOException("The APK download did not finish.")
                }
                try {
                    verifyApk(context, partial, release)
                } catch (failure: Throwable) {
                    partial.delete()
                    throw failure
                }
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                validatorFile.delete()
                emit(DownloadStatus.Progress(100))
                emit(DownloadStatus.Finished(target))
            }.flowOn(Dispatchers.IO).distinctUntilChanged()
        }

    private val Release.versionLabel: String
        get() = tagName?.takeIf { it.isNotBlank() } ?: name.orEmpty()

    private fun selectApkAsset(release: Release): AssetsItem {
        val apks = release.assets.orEmpty().filter {
            val assetName = it.name.orEmpty()
            assetName.endsWith(".apk", ignoreCase = true) &&
                !assetName.contains("debug", ignoreCase = true) &&
                it.browserDownloadUrl != null
        }
        if (apks.isEmpty()) throw IOException("This release does not contain an APK.")
        val byAbi = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
            apks.firstOrNull { asset ->
                asset.name.orEmpty().contains(abi, ignoreCase = true)
            }
        }
        return byAbi
            ?: apks.firstOrNull { it.name.orEmpty().contains("universal", ignoreCase = true) }
            ?: apks.singleOrNull()
            ?: throw IOException("This release has no APK compatible with this device: " + Build.SUPPORTED_ABIS.joinToString())
    }

    private fun File.versionName(context: Context): String =
        context.packageManager.getPackageArchiveInfo(absolutePath, 0)?.versionName.orEmpty()

    private fun verifyApk(context: Context, apk: File, release: Release? = null) {
        val manager = context.packageManager
        val signingFlag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
            }
        val archive =
            manager.getPackageArchiveInfo(apk.absolutePath, signingFlag)
                ?: throw IOException("The downloaded file is not a valid Android APK.")
        if (archive.packageName != context.packageName) {
            throw IOException("This APK belongs to a different app: " + archive.packageName)
        }
        val installed =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(signingFlag.toLong()))
            } else {
                @Suppress("DEPRECATION") manager.getPackageInfo(context.packageName, signingFlag)
            }
        fun signerDigests(info: android.content.pm.PackageInfo): Set<String> {
            val signatures =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    info.signingInfo?.apkContentsSigners
                } else {
                    @Suppress("DEPRECATION") info.signatures
                } ?: emptyArray()
            return signatures.map { signature ->
                MessageDigest.getInstance("SHA-256")
                    .digest(signature.toByteArray())
                    .joinToString("") { byte -> "%02x".format(byte) }
            }.toSet()
        }
        if (signerDigests(archive).isEmpty() || signerDigests(archive) != signerDigests(installed)) {
            throw IOException("The APK was signed with a different key. Android cannot install it as an update to this Fetch installation.")
        }
        val apkVersion = archive.versionName.toVersion()
        if (apkVersion < context.getCurrentVersion()) {
            throw IOException("The downloaded APK is older than the installed Fetch version.")
        }
        if (release != null && apkVersion.compareTo(release.versionLabel.toVersion()) != 0) {
            throw IOException("The APK version does not match the GitHub release.")
        }
    }

    @Serializable
    data class Release(
        @SerialName("html_url") val htmlUrl: String? = null,
        @SerialName("tag_name") val tagName: String? = null,
        val name: String? = null,
        val draft: Boolean? = null,
        @SerialName("prerelease") val preRelease: Boolean? = null,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("published_at") val publishedAt: String? = null,
        val assets: List<AssetsItem>? = null,
        val body: String? = null,
    )

    @Serializable
    data class AssetsItem(
        val name: String? = null,
        @SerialName("content_type") val contentType: String? = null,
        val size: Int? = null,
        @SerialName("download_count") val downloadCount: Int? = null,
        @SerialName("created_at") val createdAt: String? = null,
        @SerialName("updated_at") val updatedAt: String? = null,
        @SerialName("browser_download_url") val browserDownloadUrl: String? = null,
    )

    sealed class DownloadStatus {
        object NotYet : DownloadStatus()

        data class Progress(val percent: Int) : DownloadStatus()

        data class Finished(val file: File) : DownloadStatus()
    }

    private val pattern = Pattern.compile("""v?(\d+)\.(\d+)\.(\d+)(-(\w+)\.(\d+))?""")
    private val EMPTY_VERSION = Version.Stable()

    fun String?.toVersion(): Version =
        this?.run {
            val matcher = pattern.matcher(this)
            if (matcher.find()) {
                val major = matcher.group(1)?.toInt() ?: 0
                val minor = matcher.group(2)?.toInt() ?: 0
                val patch = matcher.group(3)?.toInt() ?: 0
                val buildNumber = matcher.group(6)?.toInt() ?: 0
                when (matcher.group(5)) {
                    "alpha" -> Version.Alpha(major, minor, patch, buildNumber)
                    "beta" -> Version.Beta(major, minor, patch, buildNumber)
                    "rc" -> Version.ReleaseCandidate(major, minor, patch, buildNumber)
                    else -> Version.Stable(major, minor, patch)
                }
            } else EMPTY_VERSION
        } ?: EMPTY_VERSION

    sealed class Version(val major: Int, val minor: Int, val patch: Int, val build: Int = 0) :
        Comparable<Version> {
        companion object {
            // private const val ABI = 1L
            private const val BUILD = 10L
            private const val VARIANT = 100L
            private const val PATCH = 10_000L
            private const val MINOR = 1_000_000L
            private const val MAJOR = 100_000_000L

            private const val STABLE = VARIANT * 4
            private const val ALPHA = VARIANT * 1
            private const val BETA = VARIANT * 2
            private const val RELEASE_CANDIDATE = VARIANT * 3
        }

        abstract fun toVersionName(): String

        abstract fun toNumber(): Long

        class Alpha(
            versionMajor: Int = 0,
            versionMinor: Int = 0,
            versionPatch: Int = 0,
            versionBuild: Int = 0,
        ) : Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-alpha.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + ALPHA
        }

        class Beta(versionMajor: Int, versionMinor: Int, versionPatch: Int, versionBuild: Int) :
            Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-beta.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + BETA
        }

        class ReleaseCandidate(
            versionMajor: Int,
            versionMinor: Int,
            versionPatch: Int,
            versionBuild: Int,
        ) : Version(versionMajor, versionMinor, versionPatch, versionBuild) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}-rc.$build"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + RELEASE_CANDIDATE
        }

        class Stable(versionMajor: Int = 0, versionMinor: Int = 0, versionPatch: Int = 0) :
            Version(versionMajor, versionMinor, versionPatch) {
            override fun toVersionName(): String = "${major}.${minor}.${patch}"

            override fun toNumber(): Long =
                major * MAJOR + minor * MINOR + patch * PATCH + build * BUILD + STABLE
            // Prioritize stable versions

        }

        override operator fun compareTo(other: Version): Int =
            this.toNumber().compareTo(other.toNumber())
    }
}
