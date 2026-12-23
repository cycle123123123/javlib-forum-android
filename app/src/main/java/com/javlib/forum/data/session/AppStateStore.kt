package com.javlib.forum.data.session

import android.content.Context
import android.util.Log
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.data.network.ForumRepository
import com.javlib.forum.data.network.ImageRequestPolicy
import com.javlib.forum.data.network.SessionStore
import com.javlib.forum.data.network.normalizeMirrorHost
import com.javlib.forum.data.update.AppUpdater
import com.javlib.forum.data.update.ReleaseInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jsoup.Jsoup
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class WebViewTask(
    val title: String,
    val url: String,
    val subtitle: String = "完成后点右上角「完成」即可自动同步会话",
    val autoFillJs: String? = null,
    val refreshOnClose: Boolean = true,
    val autoCloseOnLogin: Boolean = false,
    val autoCloseOnCloudflarePass: Boolean = false
)

data class SessionRefreshEvent(
    val refreshFeedOrTopic: Boolean,
    val refreshAccount: Boolean,
    val refreshPm: Boolean
)

data class AppUpdateState(
    val isChecking: Boolean = false,
    val availableRelease: ReleaseInfo? = null,
    val showDialog: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val isInstalling: Boolean = false,
    val installError: String? = null
)

enum class AccountAuthState {
    CONFIRMING,
    LOGGED_IN,
    LOGGED_OUT,
    UNVERIFIED
}

enum class AccountFailureKind {
    CLOUDFLARE,
    DNS,
    TIMEOUT,
    NETWORK
}

data class AppSessionState(
    val mirrorHost: String = "www.f101w.com",
    val languagePath: String = "cn",
    val darkMode: Boolean = false,
    val textOnlyMode: Boolean = false,
    val userProfile: UserProfile = UserProfile(),
    val accountAuthState: AccountAuthState = if (userProfile.loggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.LOGGED_OUT,
    val accountFailureKind: AccountFailureKind? = null,
    val isLoadingAccount: Boolean = false,
    val bookmarks: List<SavedTopicRecord> = emptyList(),
    val history: List<SavedTopicRecord> = emptyList(),
    val followedAuthors: Set<String> = emptySet(),
    val blockedAuthors: Set<String> = emptySet(),
    val webViewTask: WebViewTask? = null,
    val snackMessage: String? = null,
    val unreadPmCount: Int = 0,
    val searchHistory: List<String> = emptyList(),
    val isCheckingBookmarks: Boolean = false,
    val bookmarkCheckProgress: String = "",
    val autoCheckUpdate: Boolean = true,
    val rootSilentInstall: Boolean = true,
    val autoSilentUpdate: Boolean = false,
    val githubRepo: String = BuildConfig.GITHUB_REPO,
    val updateState: AppUpdateState = AppUpdateState()
)

class AppStateStore(
    val sessionStore: SessionStore,
    val repository: ForumRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val persistDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow(
        AppSessionState(
            mirrorHost = sessionStore.mirrorHost,
            languagePath = sessionStore.languagePath,
            darkMode = sessionStore.darkMode,
            textOnlyMode = sessionStore.textOnlyMode,
            blockedAuthors = sessionStore.blacklistCsv
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
            bookmarks = sessionStore.loadBookmarks(),
            history = sessionStore.loadHistory(),
            searchHistory = sessionStore.loadSearchHistory(),
            autoCheckUpdate = sessionStore.autoCheckUpdate,
            rootSilentInstall = sessionStore.rootSilentInstall,
            autoSilentUpdate = sessionStore.autoSilentUpdate,
            githubRepo = sessionStore.effectiveGithubRepo,
            accountAuthState = AccountAuthState.CONFIRMING
        )
    )
    val state: StateFlow<AppSessionState> = _state.asStateFlow()
    val darkModeFlow: Flow<Boolean> = _state.map { it.darkMode }.distinctUntilChanged()

    private val _refreshEvents = MutableSharedFlow<SessionRefreshEvent>(extraBufferCapacity = 8)
    val refreshEvents: SharedFlow<SessionRefreshEvent> = _refreshEvents.asSharedFlow()

    private val accountCoordinator = AccountSessionCoordinator(
        scope = scope,
        stateFlow = _state,
        fetchAccountProfile = { repository.fetchAccountProfile() },
        fetchInboxMessages = { repository.fetchPrivateMessages(outbox = false) },
        onLogDebug = { msg -> Log.d("JavLibForum", msg) },
        onLogWarn = { msg, err -> if (err != null) Log.w("JavLibForum", msg, err) else Log.w("JavLibForum", msg) },
        onFetchedAccountIdentityChanged = {
            _refreshEvents.tryEmit(
                SessionRefreshEvent(refreshFeedOrTopic = false, refreshAccount = false, refreshPm = true)
            )
        }
    )
    private var bookmarkCheckJob: Job? = null
    private val bookmarkCheckGeneration = AtomicLong(0L)
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

    fun currentSessionGeneration(): Long = accountCoordinator.currentSessionGeneration()

    fun loadAccountProfile() {
        accountCoordinator.loadAccountProfile()
    }

    fun setUnreadPmCount(count: Int) {
        accountCoordinator.setUnreadPmCount(count)
    }

    fun setUnreadPmCount(count: Int, expectedSessionGeneration: Long) {
        accountCoordinator.setUnreadPmCount(count, expectedSessionGeneration)
    }

    fun refreshUnreadPmCountSilently() {
        accountCoordinator.refreshUnreadPmCountSilently()
    }

    private fun persistHistoryAsync(list: List<SavedTopicRecord>) {
        scope.launch(persistDispatcher) {
            sessionStore.saveHistory(list)
        }
    }

    private fun persistBookmarksAsync(list: List<SavedTopicRecord>) {
        scope.launch(persistDispatcher) {
            sessionStore.saveBookmarks(list)
        }
    }

    private fun persistSearchHistoryAsync(list: List<String>) {
        scope.launch(persistDispatcher) {
            sessionStore.saveSearchHistory(list)
        }
    }

    fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        var toSave: List<String>? = null
        _state.update { s ->
            val next = (listOf(trimmed) + s.searchHistory.filterNot { it.equals(trimmed, ignoreCase = true) }).take(10)
            toSave = next
            s.copy(searchHistory = next)
        }
        toSave?.let(::persistSearchHistoryAsync)
    }

    fun removeSearchHistoryItem(query: String) {
        var toSave: List<String>? = null
        _state.update { s ->
            val next = s.searchHistory.filterNot { it.equals(query, ignoreCase = true) }
            toSave = next
            s.copy(searchHistory = next)
        }
        toSave?.let(::persistSearchHistoryAsync)
    }

    fun clearSearchHistory() {
        persistSearchHistoryAsync(emptyList())
        _state.update { it.copy(searchHistory = emptyList()) }
    }

    fun recordHistoryAndSyncBookmark(detail: TopicDetailPage) {
        val now = System.currentTimeMillis()
        var historyToSave: List<SavedTopicRecord>? = null
        var bookmarksToSave: List<SavedTopicRecord>? = null
        _state.update { s ->
            val existingBookmark = s.bookmarks.firstOrNull { it.topicId == detail.topicId }
            val existingHistory = s.history.firstOrNull { it.topicId == detail.topicId }
            val existingAuthor = existingBookmark?.author?.ifBlank { null }
                ?: existingHistory?.author?.ifBlank { null }
            val resolvedAuthor = detail.opAuthor.ifBlank {
                existingAuthor ?: detail.posts.firstOrNull()?.author.orEmpty()
            }
            val knownTotalPages = maxOf(
                existingBookmark?.lastKnownTotalPages ?: 1,
                detail.totalPages.coerceAtLeast(1)
            )
            val isViewingLastPage = detail.currentPage >= detail.totalPages.coerceAtLeast(1)
            val knownPostCount = if (isViewingLastPage) {
                detail.posts.size
            } else {
                existingBookmark?.lastKnownPostCount ?: 0
            }
            val stillHasUpdate = if (isViewingLastPage || (existingBookmark != null && existingBookmark.latestTotalPages > 0 && detail.currentPage >= existingBookmark.latestTotalPages)) {
                false
            } else {
                existingBookmark?.hasUpdate ?: false
            }

            val rec = SavedTopicRecord(
                topicId = detail.topicId,
                boardId = detail.boardId,
                boardName = detail.boardName,
                title = detail.title,
                author = resolvedAuthor,
                lastPage = detail.currentPage,
                updatedAt = now,
                lastKnownTotalPages = knownTotalPages,
                lastKnownPostCount = knownPostCount,
                latestTotalPages = if (isViewingLastPage) detail.totalPages else existingBookmark?.latestTotalPages ?: 0,
                latestPostCount = if (isViewingLastPage) detail.posts.size else existingBookmark?.latestPostCount ?: 0,
                hasUpdate = stillHasUpdate
            )
            val nextHistory = (listOf(rec) + s.history.filterNot { it.topicId == detail.topicId }).take(100)
            historyToSave = nextHistory

            val hasBookmark = existingBookmark != null
            val nextBookmarks = if (hasBookmark) {
                s.bookmarks.map { if (it.topicId == detail.topicId) rec else it }.also {
                    bookmarksToSave = it
                }
            } else {
                s.bookmarks
            }

            s.copy(history = nextHistory, bookmarks = nextBookmarks)
        }
        historyToSave?.let(::persistHistoryAsync)
        bookmarksToSave?.let(::persistBookmarksAsync)
    }

    fun toggleBookmark(detail: TopicDetailPage) {
        val currentState = _state.value
        val exists = currentState.bookmarks.any { it.topicId == detail.topicId }
        if (exists) {
            removeBookmark(detail.topicId)
        } else {
            val existingAuthor = currentState.history.firstOrNull { it.topicId == detail.topicId }
                ?.author?.ifBlank { null }
            val isLastPage = detail.currentPage >= detail.totalPages.coerceAtLeast(1)
            val rec = SavedTopicRecord(
                topicId = detail.topicId,
                boardId = detail.boardId,
                boardName = detail.boardName,
                title = detail.title,
                author = detail.opAuthor.ifBlank {
                    existingAuthor ?: detail.posts.firstOrNull()?.author.orEmpty()
                },
                lastPage = detail.currentPage,
                updatedAt = System.currentTimeMillis(),
                lastKnownTotalPages = detail.totalPages.coerceAtLeast(1),
                lastKnownPostCount = if (isLastPage) detail.posts.size else 0,
                latestTotalPages = detail.totalPages.coerceAtLeast(1),
                latestPostCount = if (isLastPage) detail.posts.size else 0,
                hasUpdate = false
            )
            val updated = listOf(rec) + currentState.bookmarks.filterNot { it.topicId == detail.topicId }
            persistBookmarksAsync(updated)
            _state.update { it.copy(bookmarks = updated, snackMessage = "已收藏该主题") }
        }
    }

    fun checkBookmarksUpdates() {
        val currentBookmarks = _state.value.bookmarks
        if (currentBookmarks.isEmpty()) {
            showSnack("暂无收藏的帖子")
            return
        }
        bookmarkCheckJob?.cancel()
        bookmarkCheckJob = scope.launch {
            runBookmarkUpdatesCheck(
                stateFlow = _state,
                generationCounter = bookmarkCheckGeneration,
                fetchDetail = { rec, targetPage ->
                    repository.fetchTopicDetail(rec.topicId, rec.boardId, targetPage)
                },
                onCloudflare = ::openCloudflareWebView,
                onPersist = ::persistBookmarksAsync,
                delayMs = 250L
            )
        }
    }

    fun removeBookmark(topicId: Int) {
        val updated = _state.value.bookmarks.filterNot { it.topicId == topicId }
        persistBookmarksAsync(updated)
        _state.update { it.copy(bookmarks = updated, snackMessage = "已取消收藏") }
    }

    fun clearHistory() {
        persistHistoryAsync(emptyList())
        _state.update { it.copy(history = emptyList(), snackMessage = "已清空看帖足迹") }
    }

    fun addFollowedAuthor(username: String) {
        _state.update { it.copy(followedAuthors = it.followedAuthors + username) }
    }

    fun removeFollowedAuthor(username: String) {
        _state.update { it.copy(followedAuthors = it.followedAuthors.filterNot { u -> u.equals(username, ignoreCase = true) }.toSet()) }
    }

    fun setBlockedAuthors(authors: Set<String>) {
        _state.update { it.copy(blockedAuthors = authors) }
    }

    fun addBlockedAuthor(username: String) {
        _state.update { it.copy(blockedAuthors = it.blockedAuthors + username) }
    }

    fun removeBlockedAuthor(username: String) {
        _state.update { it.copy(blockedAuthors = it.blockedAuthors.filterNot { u -> u.equals(username, ignoreCase = true) }.toSet()) }
    }

    fun switchMirror(host: String) {
        val nextHost = normalizeMirrorHost(host)
        val currentHost = normalizeMirrorHost(sessionStore.mirrorHost)
        if (nextHost == currentHost) return

        sessionStore.mirrorHost = nextHost
        repository.onMirrorOrSessionChanged()
        accountCoordinator.beginMirrorSwitchAndLoadAccount { s ->
            s.copy(
                mirrorHost = nextHost,
                snackMessage = "已切换镜像节点：$nextHost"
            )
        }
        _refreshEvents.tryEmit(
            SessionRefreshEvent(refreshFeedOrTopic = true, refreshAccount = false, refreshPm = true)
        )
    }

    fun switchLanguage(lang: String) {
        sessionStore.languagePath = lang
        repository.onMirrorOrSessionChanged()
        accountCoordinator.invalidateAndCancelPending(clearUnreadBadge = true)
        _state.update {
            it.copy(
                languagePath = lang,
                snackMessage = "已切换站点语言：/$lang/"
            )
        }
        loadAccountProfile()
        _refreshEvents.tryEmit(
            SessionRefreshEvent(refreshFeedOrTopic = true, refreshAccount = false, refreshPm = true)
        )
    }

    fun toggleTextOnlyMode(enabled: Boolean) {
        sessionStore.textOnlyMode = enabled
        _state.update { it.copy(textOnlyMode = enabled) }
    }

    fun toggleDarkMode(enabled: Boolean) {
        sessionStore.darkMode = enabled
        _state.update { it.copy(darkMode = enabled) }
    }

    fun openCloudflareWebView(targetUrl: String = sessionStore.buildUrl("publicgroups.php")) {
        _state.update {
            it.copy(
                webViewTask = WebViewTask(
                    title = "安全验证与同步",
                    url = targetUrl,
                    subtitle = "请在下方完成 Cloudflare 验证，通过后会自动关闭并同步 Cookie",
                    autoCloseOnCloudflarePass = true
                )
            )
        }
    }

    fun openLoginWebView() {
        _state.update {
            it.copy(
                webViewTask = WebViewTask(
                    title = "登录 JAVLibrary",
                    url = sessionStore.buildUrl("myaccount.php"),
                    subtitle = "登录成功后会自动检测并同步 Cookie 返回客户端",
                    autoCloseOnLogin = true
                )
            )
        }
    }

    fun openInAppWebView(title: String, relativeOrFullUrl: String, refreshOnClose: Boolean = false) {
        _state.update {
            it.copy(
                webViewTask = WebViewTask(
                    title = title,
                    url = sessionStore.buildUrl(relativeOrFullUrl),
                    subtitle = "已自动共享当前会话 Cookie",
                    refreshOnClose = refreshOnClose
                )
            )
        }
    }

    fun closeWebViewTask(
        message: String? = null,
        capturedAccountHtml: String? = null,
        finalUrl: String? = null
    ) {
        val task = _state.value.webViewTask
        val currentMirror = sessionStore.mirrorHost
        val isMirrorTask = task != null && (
            task.refreshOnClose ||
                task.autoCloseOnLogin ||
                task.autoCloseOnCloudflarePass ||
                ImageRequestPolicy.isMirrorHost(task.url, currentMirror) ||
                (!finalUrl.isNullOrBlank() && ImageRequestPolicy.isMirrorHost(finalUrl, currentMirror))
            )
        if (isMirrorTask) {
            val syncUrl = finalUrl?.takeIf { ImageRequestPolicy.isMirrorHost(it, currentMirror) }
                ?: task?.url?.takeIf { ImageRequestPolicy.isMirrorHost(it, currentMirror) }
                ?: sessionStore.baseLangUrl
            sessionStore.syncFromWebView(syncUrl)
            repository.onMirrorOrSessionChanged()
        }

        val immediateProfile = capturedAccountHtml?.let { html ->
            parseCapturedAccountProfile(html, finalUrl ?: task?.url.orEmpty(), currentMirror)
        }

        val isAccountAuthTask = task != null && (
            task.autoCloseOnLogin ||
                isAccountAuthMirrorUrl(task.url, currentMirror) ||
                (!finalUrl.isNullOrBlank() && isAccountAuthMirrorUrl(finalUrl, currentMirror))
            )
        val shouldRefreshSession = immediateProfile != null ||
            task?.refreshOnClose == true ||
            task?.autoCloseOnCloudflarePass == true ||
            isAccountAuthTask

        if (shouldRefreshSession) {
            if (immediateProfile != null) {
                accountCoordinator.applyImmediateLoginProfile(
                    profile = immediateProfile,
                    clearUnreadBadge = task?.autoCloseOnLogin == true,
                    updateState = { s ->
                        s.copy(
                            webViewTask = null,
                            snackMessage = message ?: s.snackMessage
                        )
                    }
                )
            } else {
                accountCoordinator.invalidateAndCancelPending(clearUnreadBadge = isAccountAuthTask)
                _state.update {
                    it.copy(
                        webViewTask = null,
                        snackMessage = message ?: it.snackMessage
                    )
                }
                accountCoordinator.loadAccountProfile()
            }
            _refreshEvents.tryEmit(
                SessionRefreshEvent(
                    refreshFeedOrTopic = true,
                    refreshAccount = false,
                    refreshPm = true
                )
            )
        } else {
            _state.update {
                it.copy(
                    webViewTask = null,
                    snackMessage = message ?: it.snackMessage
                )
            }
        }
    }

    fun showSnack(msg: String) {
        _state.update { it.copy(snackMessage = msg) }
    }

    fun clearSnack() {
        _state.update { it.copy(snackMessage = null) }
    }

    fun toggleAutoCheckUpdate(enabled: Boolean) {
        sessionStore.autoCheckUpdate = enabled
        _state.update { it.copy(autoCheckUpdate = enabled) }
    }

    fun toggleRootSilentInstall(enabled: Boolean) {
        sessionStore.rootSilentInstall = enabled
        _state.update { it.copy(rootSilentInstall = enabled) }
    }

    fun toggleAutoSilentUpdate(enabled: Boolean) {
        sessionStore.autoSilentUpdate = enabled
        _state.update { it.copy(autoSilentUpdate = enabled) }
    }

    fun updateGithubRepo(repo: String) {
        sessionStore.githubRepoOverride = repo
        val effective = sessionStore.effectiveGithubRepo
        _state.update { it.copy(githubRepo = effective, snackMessage = "更新仓库已设为：$effective") }
    }

    fun dismissUpdateDialog() {
        _state.update { it.copy(updateState = it.updateState.copy(showDialog = false, installError = null)) }
    }

    fun checkForUpdates(manual: Boolean, context: Context? = null) {
        val repo = _state.value.githubRepo.ifBlank { sessionStore.effectiveGithubRepo }
        if (_state.value.updateState.isChecking || _state.value.updateState.isDownloading) {
            if (manual) showSnack("正在检查或下载更新中...")
            return
        }
        updateCheckJob?.cancel()
        updateCheckJob = scope.launch {
            _state.update {
                it.copy(updateState = it.updateState.copy(isChecking = true, installError = null))
            }
            try {
                val release = AppUpdater.fetchLatestRelease(AppUpdater.updaterHttpClient, repo)
                if (release == null) {
                    _state.update {
                        it.copy(updateState = it.updateState.copy(isChecking = false, availableRelease = null))
                    }
                    if (manual) {
                        showSnack("仓库暂未发布任何 Release 版本")
                    }
                    return@launch
                }
                val hasNewer = AppUpdater.isNewerVersion(release.versionName, BuildConfig.VERSION_NAME)
                if (!hasNewer) {
                    _state.update {
                        it.copy(updateState = it.updateState.copy(isChecking = false, availableRelease = null))
                    }
                    if (manual) {
                        showSnack("当前已是最新版本 v${BuildConfig.VERSION_NAME}")
                    }
                    return@launch
                }

                val current = _state.value
                val shouldSilentAuto = !manual &&
                    current.autoSilentUpdate &&
                    current.rootSilentInstall &&
                    context != null
                _state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            availableRelease = release,
                            showDialog = !shouldSilentAuto
                        )
                    )
                }
                if (shouldSilentAuto) {
                    downloadAndInstallUpdate(context!!)
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(updateState = it.updateState.copy(isChecking = false)) }
                throw e
            } catch (e: Exception) {
                Log.w("JavLibForum", "checkForUpdates failed: ${e.message}", e)
                _state.update { it.copy(updateState = it.updateState.copy(isChecking = false)) }
                if (manual) {
                    showSnack(e.message ?: "检查更新失败")
                }
            }
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val release = _state.value.updateState.availableRelease ?: return
        if (_state.value.updateState.isDownloading || _state.value.updateState.isInstalling) return
        val appContext = context.applicationContext
        updateDownloadJob?.cancel()
        updateDownloadJob = scope.launch {
            _state.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isDownloading = true,
                        downloadProgress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                        installError = null
                    )
                )
            }
            try {
                val dest = File(File(appContext.cacheDir, "updates"), "javlib-forum-update.apk")
                val file = AppUpdater.downloadApk(
                    httpClient = AppUpdater.updaterHttpClient,
                    apkUrl = release.apkUrl,
                    destFile = dest
                ) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else release.apkSizeBytes
                    val progress = if (effectiveTotal > 0L) {
                        (downloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    _state.update { s ->
                        s.copy(
                            updateState = s.updateState.copy(
                                downloadedBytes = downloaded,
                                totalBytes = effectiveTotal,
                                downloadProgress = progress
                            )
                        )
                    }
                }

                val verification = AppUpdater.verifyDownloadedApk(appContext, file)
                if (!verification.valid) {
                    runCatching { if (file.exists()) file.delete() }
                    throw IOException(verification.errorMessage ?: "安装包校验失败")
                }

                if (_state.value.rootSilentInstall) {
                    _state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isDownloading = false,
                                isInstalling = true,
                                downloadProgress = 1f
                            )
                        )
                    }
                    val rootRes = AppUpdater.installApkWithRoot(file)
                    if (rootRes.success) {
                        _state.update {
                            it.copy(
                                updateState = it.updateState.copy(isInstalling = false, showDialog = false),
                                snackMessage = "Root 静默安装成功，正在重启..."
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                updateState = it.updateState.copy(isInstalling = false, showDialog = false),
                                snackMessage = "Root 静默安装失败，已切换系统安装器"
                            )
                        }
                        AppUpdater.installApkWithSystemInstaller(appContext, file)
                    }
                } else {
                    _state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isDownloading = false,
                                isInstalling = false,
                                showDialog = false
                            )
                        )
                    }
                    AppUpdater.installApkWithSystemInstaller(appContext, file)
                }
            } catch (e: CancellationException) {
                _state.update {
                    it.copy(updateState = it.updateState.copy(isDownloading = false, isInstalling = false))
                }
                throw e
            } catch (e: Exception) {
                Log.w("JavLibForum", "downloadAndInstallUpdate failed: ${e.message}", e)
                _state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            isInstalling = false,
                            installError = e.message ?: "更新失败"
                        )
                    )
                }
                if (!_state.value.updateState.showDialog) {
                    showSnack("自动更新失败：${e.message ?: "请检查网络"}")
                }
            }
        }
    }
}

internal fun isAccountAuthMirrorUrl(url: String, mirrorHost: String): Boolean {
    if (!ImageRequestPolicy.isMirrorHost(url, mirrorHost)) return false
    val path = runCatching { URI(url.trim()).path.orEmpty().lowercase(Locale.ROOT) }
        .getOrDefault("")
    val fileName = path.substringAfterLast('/')
    return fileName == "myaccount.php" ||
        fileName == "logout.php" ||
        fileName == "login.php" ||
        fileName == "register.php"
}

internal fun parseCapturedAccountProfile(html: String, url: String, mirrorHost: String): UserProfile? {
    if (!ImageRequestPolicy.isMirrorHost(url, mirrorHost)) return null
    if (Jsoup.parse(html).selectFirst("#userinfo td") == null) return null
    return ForumParser.parseAccountProfile(html, url).takeIf { it.loggedIn }
}

internal fun classifyAccountFailure(error: Throwable): AccountFailureKind {
    if (error is CloudflareChallengeException) return AccountFailureKind.CLOUDFLARE
    var cur: Throwable? = error
    while (cur != null) {
        if (cur is UnknownHostException) return AccountFailureKind.DNS
        if (cur is SocketTimeoutException) return AccountFailureKind.TIMEOUT
        val msg = cur.message.orEmpty().lowercase(Locale.ROOT)
        if (msg.contains("err_name_not_resolved") || msg.contains("unknownhost") || msg.contains("unable to resolve host")) {
            return AccountFailureKind.DNS
        }
        if (msg.contains("超时") || msg.contains("timed out") || msg.contains("timeout")) {
            return AccountFailureKind.TIMEOUT
        }
        cur = cur.cause
    }
    return AccountFailureKind.NETWORK
}

internal class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val stateFlow: MutableStateFlow<AppSessionState>,
    private val fetchAccountProfile: suspend () -> UserProfile,
    private val fetchInboxMessages: suspend () -> List<PrivateMessage>,
    private val onLogDebug: (String) -> Unit = {},
    private val onLogWarn: (String, Throwable?) -> Unit = { _, _ -> },
    private val onFetchedAccountIdentityChanged: () -> Unit = {}
) {
    private val lock = Any()
    private val sessionGeneration = AtomicLong(0L)
    private val accountGeneration = AtomicLong(0L)
    private val unreadGeneration = AtomicLong(0L)

    private var accountJob: Job? = null
    private var unreadPmJob: Job? = null

    fun currentSessionGeneration(): Long = sessionGeneration.get()

    private fun hasAccountIdentityChanged(prev: UserProfile, next: UserProfile): Boolean {
        if (prev.loggedIn != next.loggedIn) return true
        return next.loggedIn && !prev.username.equals(next.username, ignoreCase = true)
    }

    private fun isCurrentAccountLocked(originSessionGen: Long, originAccountGen: Long): Boolean =
        sessionGeneration.get() == originSessionGen && accountGeneration.get() == originAccountGen

    private fun isCurrentUnreadLocked(originSessionGen: Long, originUnreadGen: Long): Boolean =
        sessionGeneration.get() == originSessionGen && unreadGeneration.get() == originUnreadGen

    /**
     * Invalidates in-flight account and silent unread PM requests BEFORE cancelling them,
     * so stale responses, errors, or cancellations cannot write state or clear loading.
     */
    fun invalidateAndCancelPending(clearUnreadBadge: Boolean = false): Long {
        val nextSessionGen: Long
        val oldAccountJob: Job?
        val oldUnreadJob: Job?
        synchronized(lock) {
            nextSessionGen = sessionGeneration.incrementAndGet()
            accountGeneration.incrementAndGet()
            unreadGeneration.incrementAndGet()
            oldAccountJob = accountJob
            oldUnreadJob = unreadPmJob
            accountJob = null
            unreadPmJob = null
            if (clearUnreadBadge) {
                stateFlow.update { it.copy(unreadPmCount = 0) }
            }
        }
        oldAccountJob?.cancel()
        oldUnreadJob?.cancel()
        return nextSessionGen
    }

    private fun invalidateAndCancelUnreadOnly(expectedSessionGen: Long, clearUnreadBadge: Boolean) {
        val oldUnreadJob: Job?
        synchronized(lock) {
            if (sessionGeneration.get() != expectedSessionGen) return
            unreadGeneration.incrementAndGet()
            oldUnreadJob = unreadPmJob
            unreadPmJob = null
            if (clearUnreadBadge) {
                stateFlow.update { s ->
                    if (sessionGeneration.get() != expectedSessionGen) s
                    else s.copy(unreadPmCount = 0)
                }
            }
        }
        oldUnreadJob?.cancel()
    }

    /**
     * Atomically invalidates the previous mirror's profile & unread badge in a single observable
     * state update, marks account verification as CONFIRMING, cancels pending requests, and starts
     * loading the new mirror's account profile.
     */
    fun beginMirrorSwitchAndLoadAccount(
        updateState: (AppSessionState) -> AppSessionState = { it }
    ): Long {
        val nextSessionGen: Long
        val nextAccountGen: Long
        val oldAccountJob: Job?
        val oldUnreadJob: Job?
        synchronized(lock) {
            nextSessionGen = sessionGeneration.incrementAndGet()
            nextAccountGen = accountGeneration.incrementAndGet()
            unreadGeneration.incrementAndGet()
            oldAccountJob = accountJob
            oldUnreadJob = unreadPmJob
            accountJob = null
            unreadPmJob = null
            stateFlow.update { s ->
                updateState(s).copy(
                    userProfile = UserProfile(),
                    accountAuthState = AccountAuthState.CONFIRMING,
                    accountFailureKind = null,
                    isLoadingAccount = true,
                    unreadPmCount = 0
                )
            }
        }
        oldAccountJob?.cancel()
        oldUnreadJob?.cancel()
        launchAccountFetch(originSessionGen = nextSessionGen, originAccountGen = nextAccountGen)
        return nextSessionGen
    }

    fun loadAccountProfile() {
        val originAccountGen: Long
        val originSessionGen: Long
        val oldAccountJob: Job?
        synchronized(lock) {
            originAccountGen = accountGeneration.incrementAndGet()
            originSessionGen = sessionGeneration.get()
            oldAccountJob = accountJob
            accountJob = null
            stateFlow.update { s ->
                if (!isCurrentAccountLocked(originSessionGen, originAccountGen)) s
                else {
                    val keepVerifiedLoggedIn = s.userProfile.loggedIn && s.accountAuthState == AccountAuthState.LOGGED_IN
                    s.copy(
                        isLoadingAccount = true,
                        accountAuthState = if (keepVerifiedLoggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.CONFIRMING,
                        accountFailureKind = if (keepVerifiedLoggedIn) s.accountFailureKind else null
                    )
                }
            }
        }
        oldAccountJob?.cancel()
        launchAccountFetch(originSessionGen = originSessionGen, originAccountGen = originAccountGen)
    }

    private fun launchAccountFetch(originSessionGen: Long, originAccountGen: Long) {
        val job = scope.launch {
            try {
                val profile = fetchAccountProfile()
                var shouldContinue = false
                var identityChanged = false
                var effectiveSessionGen = originSessionGen
                var oldUnreadJob: Job? = null

                synchronized(lock) {
                    if (isCurrentAccountLocked(originSessionGen, originAccountGen)) {
                        shouldContinue = true
                        accountJob = null
                        val prevProfile = stateFlow.value.userProfile
                        identityChanged = hasAccountIdentityChanged(prevProfile, profile)
                        if (identityChanged) {
                            effectiveSessionGen = sessionGeneration.incrementAndGet()
                            unreadGeneration.incrementAndGet()
                            oldUnreadJob = unreadPmJob
                            unreadPmJob = null
                        } else if (!profile.loggedIn) {
                            unreadGeneration.incrementAndGet()
                            oldUnreadJob = unreadPmJob
                            unreadPmJob = null
                        }
                        val clearUnread = !profile.loggedIn || identityChanged
                        stateFlow.update { s ->
                            s.copy(
                                userProfile = profile,
                                accountAuthState = if (profile.loggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.LOGGED_OUT,
                                accountFailureKind = null,
                                isLoadingAccount = false,
                                unreadPmCount = if (clearUnread) 0 else s.unreadPmCount
                            )
                        }
                    }
                }
                if (!shouldContinue) return@launch

                onLogDebug("loadAccountProfile success: loggedIn=${profile.loggedIn}, user=${profile.username}")
                oldUnreadJob?.cancel()
                if (identityChanged) {
                    onFetchedAccountIdentityChanged()
                }

                if (profile.loggedIn) {
                    refreshUnreadPmCountSilently(expectedSessionGen = effectiveSessionGen, clearBadge = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                var logCf = false
                synchronized(lock) {
                    if (isCurrentAccountLocked(originSessionGen, originAccountGen)) {
                        accountJob = null
                        logCf = true
                        stateFlow.update { s ->
                            val keepVerifiedLoggedIn = s.userProfile.loggedIn && s.accountAuthState == AccountAuthState.LOGGED_IN
                            s.copy(
                                isLoadingAccount = false,
                                accountAuthState = if (keepVerifiedLoggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.UNVERIFIED,
                                accountFailureKind = if (keepVerifiedLoggedIn) s.accountFailureKind else AccountFailureKind.CLOUDFLARE
                            )
                        }
                    }
                }
                if (logCf) {
                    onLogWarn("loadAccountProfile hit CF: ${e.targetUrl}", null)
                }
            } catch (e: Exception) {
                var logErr = false
                val failureKind = classifyAccountFailure(e)
                synchronized(lock) {
                    if (isCurrentAccountLocked(originSessionGen, originAccountGen)) {
                        accountJob = null
                        logErr = true
                        stateFlow.update { s ->
                            val keepVerifiedLoggedIn = s.userProfile.loggedIn && s.accountAuthState == AccountAuthState.LOGGED_IN
                            s.copy(
                                isLoadingAccount = false,
                                accountAuthState = if (keepVerifiedLoggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.UNVERIFIED,
                                accountFailureKind = if (keepVerifiedLoggedIn) s.accountFailureKind else failureKind
                            )
                        }
                    }
                }
                if (logErr) {
                    onLogWarn("loadAccountProfile error: ${e.message}", e)
                }
            }
        }
        var shouldCancelNew = false
        synchronized(lock) {
            if (isCurrentAccountLocked(originSessionGen, originAccountGen) && job.isActive) {
                accountJob = job
            } else if (job.isActive) {
                shouldCancelNew = true
            }
        }
        if (shouldCancelNew) {
            job.cancel()
        }
    }

    fun applyImmediateLoginProfile(
        profile: UserProfile,
        clearUnreadBadge: Boolean = false,
        updateState: (AppSessionState) -> AppSessionState = { it }
    ): Long {
        val nextSessionGen: Long
        val oldAccountJob: Job?
        val oldUnreadJob: Job?
        synchronized(lock) {
            nextSessionGen = sessionGeneration.incrementAndGet()
            accountGeneration.incrementAndGet()
            unreadGeneration.incrementAndGet()
            oldAccountJob = accountJob
            oldUnreadJob = unreadPmJob
            accountJob = null
            unreadPmJob = null
            stateFlow.update { s ->
                val clearUnread = clearUnreadBadge || hasAccountIdentityChanged(s.userProfile, profile)
                updateState(s).copy(
                    userProfile = profile,
                    accountAuthState = if (profile.loggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.LOGGED_OUT,
                    accountFailureKind = null,
                    isLoadingAccount = false,
                    unreadPmCount = if (clearUnread) 0 else s.unreadPmCount
                )
            }
        }
        oldAccountJob?.cancel()
        oldUnreadJob?.cancel()
        if (profile.loggedIn) {
            refreshUnreadPmCountSilently(expectedSessionGen = nextSessionGen, clearBadge = false)
        } else {
            invalidateAndCancelUnreadOnly(expectedSessionGen = nextSessionGen, clearUnreadBadge = true)
        }
        return nextSessionGen
    }

    fun setUnreadPmCount(count: Int, expectedSessionGen: Long = sessionGeneration.get()) {
        val oldUnreadJob: Job?
        synchronized(lock) {
            if (sessionGeneration.get() != expectedSessionGen) return
            unreadGeneration.incrementAndGet()
            oldUnreadJob = unreadPmJob
            unreadPmJob = null
            stateFlow.update { s ->
                if (sessionGeneration.get() != expectedSessionGen) s
                else s.copy(unreadPmCount = count.coerceAtLeast(0))
            }
        }
        oldUnreadJob?.cancel()
    }

    fun refreshUnreadPmCountSilently(
        expectedSessionGen: Long = sessionGeneration.get(),
        clearBadge: Boolean = false
    ) {
        val originUnreadGen: Long
        val oldUnreadJob: Job?
        synchronized(lock) {
            if (sessionGeneration.get() != expectedSessionGen) return
            originUnreadGen = unreadGeneration.incrementAndGet()
            oldUnreadJob = unreadPmJob
            unreadPmJob = null
            if (clearBadge) {
                stateFlow.update { s ->
                    if (!isCurrentUnreadLocked(expectedSessionGen, originUnreadGen)) s
                    else s.copy(unreadPmCount = 0)
                }
            }
        }
        oldUnreadJob?.cancel()

        val job = scope.launch {
            try {
                val list = fetchInboxMessages()
                synchronized(lock) {
                    if (isCurrentUnreadLocked(expectedSessionGen, originUnreadGen)) {
                        unreadPmJob = null
                        stateFlow.update { it.copy(unreadPmCount = list.count { pm -> pm.unread }) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                synchronized(lock) {
                    if (isCurrentUnreadLocked(expectedSessionGen, originUnreadGen)) {
                        unreadPmJob = null
                    }
                }
                // Silent background badge refresh: never pop login or CF modals automatically
            }
        }
        var shouldCancelNew = false
        synchronized(lock) {
            if (isCurrentUnreadLocked(expectedSessionGen, originUnreadGen) && job.isActive) {
                unreadPmJob = job
            } else if (job.isActive) {
                shouldCancelNew = true
            }
        }
        if (shouldCancelNew) {
            job.cancel()
        }
    }
}

internal data class BookmarkCheckResultEntry(
    val snapshot: SavedTopicRecord,
    val latestTotalPages: Int,
    val latestPostCount: Int,
    val hasNew: Boolean
)

internal data class BookmarkMergeResult(
    val bookmarks: List<SavedTopicRecord>,
    val foundUpdates: Int,
    val skippedStaleCount: Int
)

internal fun mergeBookmarkCheckResults(
    currentBookmarks: List<SavedTopicRecord>,
    resultsByTopicId: Map<Int, BookmarkCheckResultEntry>
): BookmarkMergeResult {
    var mergedNewCount = 0
    var skippedStaleCount = 0
    val merged = currentBookmarks.map { item ->
        val entry = resultsByTopicId[item.topicId]
        if (entry != null) {
            if (item == entry.snapshot) {
                if (entry.hasNew) mergedNewCount++
                item.copy(
                    latestTotalPages = entry.latestTotalPages,
                    latestPostCount = entry.latestPostCount,
                    hasUpdate = entry.hasNew || item.hasUpdate
                )
            } else {
                skippedStaleCount++
                item
            }
        } else {
            item
        }
    }
    return BookmarkMergeResult(
        bookmarks = merged,
        foundUpdates = mergedNewCount,
        skippedStaleCount = skippedStaleCount
    )
}

internal fun formatBookmarkCheckSummary(
    foundUpdates: Int,
    successCount: Int,
    failureCount: Int,
    limitedToFirst15: Boolean,
    skippedStaleCount: Int = 0
): String {
    if (successCount == 0 && failureCount > 0) {
        return if (limitedToFirst15) {
            "检查失败：$failureCount 篇收藏贴请求失败（仅检查前 15 篇）"
        } else {
            "检查失败：$failureCount 篇收藏贴请求失败"
        }
    }
    val hasPartialOrSkipped = limitedToFirst15 || failureCount > 0 || skippedStaleCount > 0
    val base = when {
        foundUpdates > 0 -> "检查完成：发现 $foundUpdates 篇收藏贴有新回复"
        hasPartialOrSkipped -> "检查完成：未发现新的收藏回复"
        else -> "检查完成：所有收藏贴均为最新"
    }
    val notes = buildList {
        if (failureCount > 0) add("成功 $successCount 篇，失败 $failureCount 篇")
        if (skippedStaleCount > 0) add("跳过 $skippedStaleCount 篇已变更项")
        if (limitedToFirst15) add("仅检查前 15 篇")
    }
    return if (notes.isEmpty()) base else "$base（${notes.joinToString("，")}）"
}

internal suspend fun runBookmarkUpdatesCheck(
    stateFlow: MutableStateFlow<AppSessionState>,
    generationCounter: AtomicLong,
    fetchDetail: suspend (SavedTopicRecord, Int) -> TopicDetailPage,
    onCloudflare: (String) -> Unit,
    onPersist: (List<SavedTopicRecord>) -> Unit,
    delayMs: Long = 250L
) {
    val gen = generationCounter.incrementAndGet()
    val snapshotBookmarks = stateFlow.value.bookmarks
    val targets = snapshotBookmarks.take(15)
    val limitedToFirst15 = snapshotBookmarks.size > 15
    if (targets.isEmpty()) return

    var successCount = 0
    var failureCount = 0
    val resultsByTopicId = HashMap<Int, BookmarkCheckResultEntry>(targets.size)

    stateFlow.update { s ->
        if (generationCounter.get() != gen) s
        else s.copy(isCheckingBookmarks = true, bookmarkCheckProgress = "0/${targets.size}")
    }

    try {
        for ((idx, rec) in targets.withIndex()) {
            if (generationCounter.get() != gen) return
            stateFlow.update { s ->
                if (generationCounter.get() != gen) s
                else s.copy(bookmarkCheckProgress = "${idx + 1}/${targets.size}")
            }
            val targetPage = rec.lastKnownTotalPages.coerceAtLeast(rec.lastPage)
            val detail = try {
                fetchDetail(rec, targetPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (generationCounter.get() == gen) {
                    stateFlow.update { s ->
                        if (generationCounter.get() != gen) s
                        else s.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "")
                    }
                    onCloudflare(e.targetUrl)
                }
                return
            } catch (_: Exception) {
                failureCount++
                continue
            }

            successCount++
            val newTotalPages = detail.totalPages.coerceAtLeast(1)
            val newPostCount = detail.posts.size
            val hasNew = newTotalPages > rec.lastKnownTotalPages ||
                (newTotalPages == rec.lastKnownTotalPages && rec.lastKnownPostCount > 0 && newPostCount > rec.lastKnownPostCount)

            resultsByTopicId[rec.topicId] = BookmarkCheckResultEntry(
                snapshot = rec,
                latestTotalPages = newTotalPages,
                latestPostCount = newPostCount,
                hasNew = hasNew
            )
            if (idx < targets.lastIndex && delayMs > 0L) {
                delay(delayMs)
            }
        }

        var toSave: List<SavedTopicRecord>? = null
        stateFlow.update { s ->
            if (generationCounter.get() != gen) return@update s
            val mergeResult = mergeBookmarkCheckResults(s.bookmarks, resultsByTopicId)
            if (mergeResult.bookmarks != s.bookmarks) {
                toSave = mergeResult.bookmarks
            }
            s.copy(
                bookmarks = mergeResult.bookmarks,
                isCheckingBookmarks = false,
                bookmarkCheckProgress = "",
                snackMessage = formatBookmarkCheckSummary(
                    foundUpdates = mergeResult.foundUpdates,
                    successCount = successCount,
                    failureCount = failureCount,
                    limitedToFirst15 = limitedToFirst15,
                    skippedStaleCount = mergeResult.skippedStaleCount
                )
            )
        }
        if (generationCounter.get() == gen) {
            toSave?.let(onPersist)
        }
    } catch (e: CancellationException) {
        stateFlow.update { s ->
            if (generationCounter.get() != gen) s
            else s.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "")
        }
        throw e
    }
}
