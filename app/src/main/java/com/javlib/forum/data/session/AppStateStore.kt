package com.javlib.forum.data.session

import android.content.Context
import android.util.Log
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.data.network.ForumRepository
import com.javlib.forum.data.network.ImageRequestPolicy
import com.javlib.forum.data.network.SessionStore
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
import java.io.File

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

data class AppSessionState(
    val mirrorHost: String = "www.f101w.com",
    val languagePath: String = "cn",
    val darkMode: Boolean = false,
    val textOnlyMode: Boolean = false,
    val userProfile: UserProfile = UserProfile(),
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
            githubRepo = sessionStore.effectiveGithubRepo
        )
    )
    val state: StateFlow<AppSessionState> = _state.asStateFlow()
    val darkModeFlow: Flow<Boolean> = _state.map { it.darkMode }.distinctUntilChanged()

    private val _refreshEvents = MutableSharedFlow<SessionRefreshEvent>(extraBufferCapacity = 8)
    val refreshEvents: SharedFlow<SessionRefreshEvent> = _refreshEvents.asSharedFlow()

    private var unreadPmJob: Job? = null
    private var bookmarkCheckJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

    fun loadAccountProfile() {
        scope.launch {
            _state.update { it.copy(isLoadingAccount = true) }
            try {
                val profile = repository.fetchAccountProfile()
                Log.d("JavLibForum", "loadAccountProfile success: loggedIn=${profile.loggedIn}, user=${profile.username}")
                _state.update { it.copy(userProfile = profile, isLoadingAccount = false) }
                if (profile.loggedIn) {
                    refreshUnreadPmCountSilently()
                } else {
                    setUnreadPmCount(0)
                }
            } catch (e: CloudflareChallengeException) {
                Log.w("JavLibForum", "loadAccountProfile hit CF: ${e.targetUrl}")
                _state.update { it.copy(isLoadingAccount = false) }
            } catch (e: Exception) {
                Log.w("JavLibForum", "loadAccountProfile error: ${e.message}", e)
                _state.update { it.copy(isLoadingAccount = false) }
            }
        }
    }

    fun setUnreadPmCount(count: Int) {
        _state.update { it.copy(unreadPmCount = count.coerceAtLeast(0)) }
    }

    fun refreshUnreadPmCountSilently() {
        unreadPmJob?.cancel()
        unreadPmJob = scope.launch {
            try {
                val list = repository.fetchPrivateMessages(outbox = false)
                _state.update { it.copy(unreadPmCount = list.count { pm -> pm.unread }) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Silent background badge refresh: never pop login or CF modals automatically
            }
        }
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
            val targets = currentBookmarks.take(15)
            var foundUpdates = 0
            val updatedMap = HashMap<Int, SavedTopicRecord>(targets.size)
            _state.update {
                it.copy(
                    isCheckingBookmarks = true,
                    bookmarkCheckProgress = "0/${targets.size}"
                )
            }
            try {
                for ((idx, rec) in targets.withIndex()) {
                    _state.update {
                        it.copy(bookmarkCheckProgress = "${idx + 1}/${targets.size}")
                    }
                    val targetPage = rec.lastKnownTotalPages.coerceAtLeast(rec.lastPage)
                    val detail = try {
                        repository.fetchTopicDetail(rec.topicId, rec.boardId, targetPage)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: CloudflareChallengeException) {
                        _state.update { it.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "") }
                        openCloudflareWebView(e.targetUrl)
                        return@launch
                    } catch (_: Exception) {
                        continue
                    }

                    val newTotalPages = detail.totalPages.coerceAtLeast(1)
                    val newPostCount = detail.posts.size
                    val hasNew = newTotalPages > rec.lastKnownTotalPages ||
                        (newTotalPages == rec.lastKnownTotalPages && rec.lastKnownPostCount > 0 && newPostCount > rec.lastKnownPostCount)
                    if (hasNew) foundUpdates++

                    updatedMap[rec.topicId] = rec.copy(
                        latestTotalPages = newTotalPages,
                        latestPostCount = newPostCount,
                        hasUpdate = hasNew || rec.hasUpdate
                    )
                    if (idx < targets.lastIndex) {
                        delay(250L)
                    }
                }

                var toSave: List<SavedTopicRecord>? = null
                _state.update { s ->
                    val merged = s.bookmarks.map { item -> updatedMap[item.topicId] ?: item }
                    toSave = merged
                    s.copy(
                        bookmarks = merged,
                        isCheckingBookmarks = false,
                        bookmarkCheckProgress = "",
                        snackMessage = if (foundUpdates > 0) {
                            "检查完成：发现 $foundUpdates 篇收藏贴有新回复"
                        } else {
                            "检查完成：所有收藏贴均为最新"
                        }
                    )
                }
                toSave?.let(::persistBookmarksAsync)
            } catch (e: CancellationException) {
                _state.update { it.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "") }
                throw e
            }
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
        sessionStore.mirrorHost = host
        repository.onMirrorOrSessionChanged()
        _state.update {
            it.copy(
                mirrorHost = sessionStore.mirrorHost,
                snackMessage = "已切换镜像节点：${sessionStore.mirrorHost}"
            )
        }
        loadAccountProfile()
        _refreshEvents.tryEmit(
            SessionRefreshEvent(refreshFeedOrTopic = true, refreshAccount = false, refreshPm = true)
        )
    }

    fun switchLanguage(lang: String) {
        sessionStore.languagePath = lang
        repository.onMirrorOrSessionChanged()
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

    fun closeWebViewTask(message: String? = null, capturedAccountHtml: String? = null) {
        val task = _state.value.webViewTask
        val isMirrorTask = task == null ||
            task.refreshOnClose ||
            ImageRequestPolicy.isMirrorHost(task.url, sessionStore.mirrorHost)
        if (isMirrorTask) {
            sessionStore.syncFromWebView(task?.url ?: sessionStore.baseLangUrl)
            repository.onMirrorOrSessionChanged()
        }

        val immediateProfile = capturedAccountHtml?.let { html ->
            runCatching { ForumParser.parseAccountProfile(html) }.getOrNull()
        }?.takeIf { it.loggedIn }

        _state.update {
            it.copy(
                webViewTask = null,
                userProfile = immediateProfile ?: it.userProfile,
                snackMessage = message ?: it.snackMessage
            )
        }
        if (task?.refreshOnClose == true) {
            if (immediateProfile == null) {
                loadAccountProfile()
            } else if (immediateProfile.loggedIn) {
                refreshUnreadPmCountSilently()
            }
            _refreshEvents.tryEmit(
                SessionRefreshEvent(
                    refreshFeedOrTopic = true,
                    refreshAccount = immediateProfile == null,
                    refreshPm = true
                )
            )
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
                val release = AppUpdater.fetchLatestRelease(repository.httpClient, repo)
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
                    httpClient = repository.httpClient,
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
