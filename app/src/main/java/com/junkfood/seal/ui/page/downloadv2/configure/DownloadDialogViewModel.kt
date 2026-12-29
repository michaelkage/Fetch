package com.junkfood.seal.ui.page.downloadv2.configure

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.junkfood.seal.database.objects.CommandTemplate
import com.junkfood.seal.download.DownloaderV2
import com.junkfood.seal.download.Task
import com.junkfood.seal.download.TaskFactory
import com.junkfood.seal.util.DownloadUtil
import com.junkfood.seal.util.PlaylistResult
import com.junkfood.seal.util.VideoInfo
import com.junkfood.seal.util.YoutubeDLInfo
import com.junkfood.seal.util.TikTokPhotoResolver
import com.junkfood.seal.util.SnapchatSpotlightResolver
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "DownloadDialogViewModel"

class DownloadDialogViewModel(private val downloader: DownloaderV2) : ViewModel() {

    sealed interface SelectionState {
        data object Idle : SelectionState

        data class PlaylistSelection(val result: PlaylistResult) : SelectionState

        data class FormatSelection(val info: VideoInfo) : SelectionState
    }

    sealed interface SheetState {
        data object InputUrl : SheetState

        data class Configure(val urlList: List<String>) : SheetState

        data class Loading(val taskKey: String, val job: Job) : SheetState

        data class Error(val action: Action, val throwable: Throwable) : SheetState
    }

    sealed interface SheetValue {
        data object Expanded : SheetValue

        data object Hidden : SheetValue
    }

    sealed interface Action {
        data object HideSheet : Action

        data class ShowSheet(val urlList: List<String>? = null) : Action

        data class ProceedWithURLs(val urlList: List<String>) : Action

        data object Reset : Action

        data class FetchPlaylist(
            val url: String,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class FetchFormats(
            val url: String,
            val audioOnly: Boolean,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class DownloadWithPreset(
            val urlList: List<String>,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data class RunCommand(
            val url: String,
            val template: CommandTemplate,
            val preferences: DownloadUtil.DownloadPreferences,
        ) : Action

        data object Cancel : Action
    }

    private val mSelectionStateFlow: MutableStateFlow<SelectionState> =
        MutableStateFlow(SelectionState.Idle)
    private val mSheetStateFlow: MutableStateFlow<SheetState> =
        MutableStateFlow(SheetState.InputUrl)
    private val mSheetValueFlow: MutableStateFlow<SheetValue> = MutableStateFlow(SheetValue.Hidden)

    val selectionStateFlow = mSelectionStateFlow.asStateFlow()
    val sheetStateFlow = mSheetStateFlow.asStateFlow()
    val sheetValueFlow = mSheetValueFlow.asStateFlow()

    private val sheetState
        get() = sheetStateFlow.value

    fun postAction(action: Action) {
        with(action) {
            when (this) {
                is Action.ProceedWithURLs -> proceedWithUrls(this)
                is Action.FetchFormats -> fetchFormat(this)
                is Action.FetchPlaylist -> fetchPlaylist(this)
                is Action.DownloadWithPreset -> downloadWithPreset(urlList, preferences)
                is Action.RunCommand -> runCommand(url, template, preferences)
                Action.HideSheet -> hideDialog()
                is Action.ShowSheet -> showDialog(this)
                Action.Cancel -> cancel()
                Action.Reset -> resetSelectionState()
            }
        }
    }

    private fun proceedWithUrls(action: Action.ProceedWithURLs) {
        mSheetStateFlow.update { SheetState.Configure(action.urlList) }
    }

    private fun fetchPlaylist(action: Action.FetchPlaylist) {
        val (url, preferences) = action
        val taskKey =
            when {
                TikTokPhotoResolver.canHandle(url) -> "FetchTikTok_$url"
                SnapchatSpotlightResolver.canHandle(url) -> "FetchSnapchat_$url"
                else -> "FetchPlaylist_$url"
            }

        val job =
            viewModelScope.launch(Dispatchers.IO) {
                val extractionResult: Result<YoutubeDLInfo> =
                    when {
                        TikTokPhotoResolver.canHandle(url) -> {
                            val photoResult = TikTokPhotoResolver.resolve(url, taskKey)
                            if (photoResult.isSuccess) {
                                photoResult.map { it as YoutubeDLInfo }
                            } else {
                                DownloadUtil.withExtractorRecovery {
                                    DownloadUtil.getPlaylistOrVideoInfo(
                                        playlistURL = url,
                                        downloadPreferences = preferences,
                                    )
                                }
                            }
                        }
                        SnapchatSpotlightResolver.canHandle(url) -> {
                            val snapchatResult = SnapchatSpotlightResolver.resolve(url, taskKey)
                            if (snapchatResult.isSuccess) {
                                snapchatResult.map { it as YoutubeDLInfo }
                            } else {
                                DownloadUtil.withExtractorRecovery {
                                    DownloadUtil.getPlaylistOrVideoInfo(
                                        playlistURL = url,
                                        downloadPreferences = preferences,
                                    )
                                }
                            }
                        }
                        else ->
                            DownloadUtil.withExtractorRecovery {
                                DownloadUtil.getPlaylistOrVideoInfo(
                                    playlistURL = url,
                                    downloadPreferences = preferences,
                                )
                            }
                    }
                if (!currentCoroutineContext().isActive) return@launch
                extractionResult
                    .onSuccess { info ->
                        withContext(Dispatchers.Main) {
                            when (info) {
                                is PlaylistResult -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.PlaylistSelection(result = info)
                                    }
                                }

                                is VideoInfo -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.FormatSelection(info = info)
                                    }
                                }
                            }
                            mSheetStateFlow.update { SheetState.InputUrl }
                            hideDialog()
                        }
                    }
                    .onFailure { th ->
                        if (!currentCoroutineContext().isActive) return@onFailure
                        mSheetStateFlow.update { SheetState.Error(action = action, throwable = th) }
                    }
            }
        mSheetStateFlow.update { SheetState.Loading(taskKey = taskKey, job = job) }
    }

    private fun fetchFormat(action: Action.FetchFormats) {
        val (url, audioOnly, preferences) = action
        val taskKey =
            when {
                TikTokPhotoResolver.canHandle(url) -> "FetchTikTok_$url"
                SnapchatSpotlightResolver.canHandle(url) -> "FetchSnapchat_$url"
                else -> "FetchFormat_$url"
            }
        val effectivePreferences = preferences.copy(extractAudio = audioOnly)

        val job =
            viewModelScope.launch(Dispatchers.IO) {
                val extractionResult: Result<YoutubeDLInfo> =
                    when {
                        TikTokPhotoResolver.canHandle(url) -> {
                            val photoResult = TikTokPhotoResolver.resolve(url, taskKey)
                            if (photoResult.isSuccess) {
                                photoResult.map { it as YoutubeDLInfo }
                            } else {
                                DownloadUtil.withExtractorRecovery {
                                    DownloadUtil.getPlaylistOrVideoInfo(
                                        playlistURL = url,
                                        downloadPreferences = effectivePreferences,
                                        taskKey = taskKey,
                                    )
                                }
                            }
                        }

                        SnapchatSpotlightResolver.canHandle(url) -> {
                            val snapchatResult = SnapchatSpotlightResolver.resolve(url, taskKey)
                            if (snapchatResult.isSuccess) {
                                snapchatResult.map { it as YoutubeDLInfo }
                            } else {
                                DownloadUtil.withExtractorRecovery {
                                    DownloadUtil.getPlaylistOrVideoInfo(
                                        playlistURL = url,
                                        downloadPreferences = effectivePreferences,
                                        taskKey = taskKey,
                                    )
                                }
                            }
                        }

                        isSocialCollectionCandidate(url) ->
                            DownloadUtil.withExtractorRecovery {
                                DownloadUtil.getPlaylistOrVideoInfo(
                                    playlistURL = url,
                                    downloadPreferences = effectivePreferences,
                                    taskKey = taskKey,
                                )
                            }

                        else ->
                            DownloadUtil.withExtractorRecovery {
                                DownloadUtil.fetchVideoInfoFromUrl(
                                    url = url,
                                    preferences = effectivePreferences,
                                    taskKey = taskKey,
                                ).map { it as YoutubeDLInfo }
                            }
                    }

                extractionResult
                    .onSuccess { info ->
                        withContext(Dispatchers.Main) {
                            when (info) {
                                is PlaylistResult -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.PlaylistSelection(result = info)
                                    }
                                }

                                is VideoInfo -> {
                                    mSelectionStateFlow.update {
                                        SelectionState.FormatSelection(info = info)
                                    }
                                }
                            }
                            hideDialog()
                        }
                    }
                    .onFailure { throwable ->
                        withContext(Dispatchers.Main) {
                            mSheetStateFlow.update { SheetState.Error(action, throwable = throwable) }
                        }
                    }
            }

        mSheetStateFlow.update { SheetState.Loading(taskKey = taskKey, job = job) }
    }

    private fun downloadWithPreset(
        urlList: List<String>,
        preferences: DownloadUtil.DownloadPreferences,
    ) {
        val specialMediaUrl =
            urlList.firstOrNull {
                TikTokPhotoResolver.canHandle(it) || SnapchatSpotlightResolver.canHandle(it)
            }
        if (specialMediaUrl != null) {
            urlList.filterNot { it == specialMediaUrl }
                .forEach { url ->
                    if (isSocialCollectionCandidate(url)) {
                        resolveAndQueueSocialPreset(url, preferences)
                    } else {
                        downloader.enqueue(Task(url = url, preferences = preferences))
                    }
                }
            fetchPlaylist(Action.FetchPlaylist(specialMediaUrl, preferences))
            return
        }
        urlList.forEach { url ->
            if (isSocialCollectionCandidate(url)) {
                resolveAndQueueSocialPreset(url, preferences)
            } else {
                downloader.enqueue(Task(url = url, preferences = preferences))
            }
        }
        hideDialog()
    }

    /**
     * Inspect social links that commonly contain carousels or multi-item posts before queueing.
     * Single-video results reuse their fetched metadata; playlist results become one queue task
     * per entry. If inspection fails, preserve the normal downloader path.
     */
    private fun resolveAndQueueSocialPreset(
        url: String,
        preferences: DownloadUtil.DownloadPreferences,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val result =
                DownloadUtil.withExtractorRecovery {
                    DownloadUtil.getPlaylistOrVideoInfo(
                        playlistURL = url,
                        downloadPreferences = preferences,
                    )
                }

            withContext(Dispatchers.Main) {
                when (val info = result.getOrNull()) {
                    is VideoInfo -> {
                        val task = Task(url = info.originalUrl ?: info.webpageUrl ?: url, preferences = preferences)
                        val state =
                            Task.State(
                                downloadState = Task.DownloadState.ReadyWithInfo,
                                videoInfo = info,
                                viewState = Task.ViewState.fromVideoInfo(info),
                            )
                        downloader.enqueue(task, state)
                    }

                    is PlaylistResult -> {
                        val entries = info.entries.orEmpty()
                        if (entries.isEmpty()) {
                            downloader.enqueue(Task(url = url, preferences = preferences))
                        } else {
                            val indexes =
                                if (preferences.downloadPlaylist) {
                                    (1..entries.size).toList()
                                } else {
                                    listOf(1)
                                }
                            TaskFactory.createWithPlaylistResult(
                                playlistUrl = url,
                                indexList = indexes,
                                playlistResult = info,
                                preferences = preferences,
                            ).forEach(downloader::enqueue)
                        }
                    }

                    null -> downloader.enqueue(Task(url = url, preferences = preferences))
                }
            }
        }
    }

    private fun isSocialCollectionCandidate(url: String): Boolean {
        val host =
            runCatching { java.net.URI(url).host?.lowercase() }
                .getOrNull()
                ?: return false
        return host == "instagram.com" ||
            host.endsWith(".instagram.com") ||
            host == "facebook.com" ||
            host.endsWith(".facebook.com") ||
            host == "fb.watch" ||
            host == "pinterest.com" ||
            host.endsWith(".pinterest.com") ||
            host == "pin.it"
    }

    private fun runCommand(
        url: String,
        template: CommandTemplate,
        preferences: DownloadUtil.DownloadPreferences,
    ) {
        val task =
            Task(
                url = url,
                type = Task.TypeInfo.CustomCommand(template = template),
                preferences = preferences,
            )
        downloader.enqueue(task)
    }

    private fun hideDialog() {
        mSheetValueFlow.update { SheetValue.Hidden }
        when (sheetState) {
            is SheetState.Loading -> {
                cancel()
            }

            else -> {}
        }
    }

    private fun showDialog(action: Action.ShowSheet) {
        val urlList = action.urlList
        if (!urlList.isNullOrEmpty()) {
            mSheetStateFlow.update { SheetState.Configure(urlList) }
        } else {
            mSheetStateFlow.update { SheetState.InputUrl }
        }
        mSheetValueFlow.update { SheetValue.Expanded }
    }

    private fun cancel(): Boolean {
        return when (val state = sheetState) {
            is SheetState.Loading -> {
                val nativeResolver =
                    when {
                        state.taskKey.startsWith("FetchTikTok_") -> {
                            TikTokPhotoResolver.cancel(state.taskKey)
                            true
                        }
                        state.taskKey.startsWith("FetchSnapchat_") -> {
                            SnapchatSpotlightResolver.cancel(state.taskKey)
                            true
                        }
                        else -> false
                    }
                val res = YoutubeDL.destroyProcessById(id = state.taskKey)
                if (res || nativeResolver) state.job.cancel()
                return res || nativeResolver
            }
            else -> false
        }
    }

    private fun resetSelectionState() {
        mSelectionStateFlow.update { SelectionState.Idle }
    }
}
