package com.javlib.forum.data.session

import android.util.Log
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.model.VideoDetail
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.data.network.ForumRepository
import com.javlib.forum.data.network.ImageRequestPolicy
import com.javlib.forum.data.network.SessionStore
import com.javlib.forum.data.network.ThemeMode
import com.javlib.forum.data.network.normalizeMirrorHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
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
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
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
    val refreshPm: Boolean,
    val siteChanged: Boolean = false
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
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val textOnlyMode: Boolean = false,
    val userProfile: UserProfile = UserProfile(),
    val accountAuthState: AccountAuthState = if (userProfile.loggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.LOGGED_OUT,
    val accountFailureKind: AccountFailureKind? = null,
    val isLoadingAccount: Boolean = false,
    val bookmarks: List<SavedTopicRecord> = emptyList(),
    val history: List<SavedTopicRecord> = emptyList(),
    val videoBookmarks: List<SavedVideoRecord> = emptyList(),
    val videoHistory: List<SavedVideoRecord> = emptyList(),
    val followedAuthors: Set<String> = emptySet(),
    val blockedAuthors: Set<String> = emptySet(),
    val webViewTask: WebViewTask? = null,
    val snackMessage: String? = null,
    val unreadPmCount: Int = 0,
    val isCheckingBookmarks: Boolean = false,
    val bookmarkCheckProgress: String = ""
)

class AppStateStore(
    val sessionStore: SessionStore,
    val repository: ForumRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val localRecords = LocalForumRecords(sessionStore, scope)

    private val _state = MutableStateFlow(
        AppSessionState(
            mirrorHost = sessionStore.mirrorHost,
            languagePath = sessionStore.languagePath,
            themeMode = sessionStore.themeMode,
            textOnlyMode = sessionStore.textOnlyMode,
            blockedAuthors = sessionStore.selectBlockOwner(""),
            bookmarks = localRecords.loadBookmarks(),
            history = localRecords.loadHistory(),
            videoBookmarks = localRecords.loadVideoBookmarks(),
            videoHistory = localRecords.loadVideoHistory(),
            accountAuthState = AccountAuthState.CONFIRMING
        )
    )
    val state: StateFlow<AppSessionState> = _state.asStateFlow()
    val themeModeFlow: Flow<ThemeMode> = _state.map { it.themeMode }.distinctUntilChanged()

    private val _refreshEvents = MutableSharedFlow<SessionRefreshEvent>(extraBufferCapacity = 8)
    val refreshEvents: SharedFlow<SessionRefreshEvent> = _refreshEvents.asSharedFlow()

    private val accountCoordinator = AccountSessionCoordinator(
        scope = scope,
        stateFlow = _state,
        fetchAccountProfile = { repository.fetchAccountProfile() },
        fetchInboxMessages = { fetchPrivateMessages(outbox = false) },
        onLogDebug = { msg -> Log.d("JavLibForum", msg) },
        onLogWarn = { msg, err -> if (err != null) Log.w("JavLibForum", msg, err) else Log.w("JavLibForum", msg) },
        restoreBlocks = { profile ->
            sessionStore.selectBlockOwner(if (profile.loggedIn) profile.username else "")
        },
        onFetchedAccountIdentityChanged = {
            _refreshEvents.tryEmit(
                SessionRefreshEvent(refreshFeedOrTopic = false, refreshAccount = false, refreshPm = true)
            )
        }
    )
    private var logoutJob: Job? = null
    private var bookmarkCheckJob: Job? = null
    private val bookmarkCheckGeneration = AtomicLong(0L)

    fun currentSessionGeneration(): Long = accountCoordinator.currentSessionGeneration()

    private val inboxLock = Any()
    private var inboxRequest: Pair<Long, Deferred<List<PrivateMessage>>>? = null

    suspend fun fetchPrivateMessages(outbox: Boolean): List<PrivateMessage> {
        if (outbox) return repository.fetchPrivateMessages(outbox = true)
        val request = synchronized(inboxLock) {
            val session = currentSessionGeneration()
            inboxRequest?.takeIf { (owner, job) -> owner == session && !job.isCompleted }?.second
                ?: scope.async(start = CoroutineStart.LAZY) {
                    if (currentSessionGeneration() != session) throw CancellationException("私信会话已变化")
                    repository.fetchPrivateMessages(outbox = false)
                }.also { job ->
                    inboxRequest = session to job
                    job.invokeOnCompletion {
                        synchronized(inboxLock) {
                            if (inboxRequest?.second === job) inboxRequest = null
                        }
                    }
                }
        }
        return request.await()
    }

    fun loadAccountProfile() {
        accountCoordinator.loadAccountProfile()
    }

    fun logoutAccount() {
        if (logoutJob?.isActive == true) return
        val origin = currentSessionGeneration()
        logoutJob = scope.launch {
            try {
                repository.logoutAccount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentSessionGeneration() == origin) {
                    showSnack(e.message ?: "未能确认退出登录，请重试")
                }
                return@launch
            }
            if (currentSessionGeneration() != origin) return@launch
            repository.onMirrorOrSessionChanged()
            accountCoordinator.applyImmediateLoginProfile(UserProfile(loggedIn = false), clearUnreadBadge = true)
            _refreshEvents.emit(
                SessionRefreshEvent(
                    refreshFeedOrTopic = true,
                    refreshAccount = true,
                    refreshPm = true
                )
            )
            showSnack("已退出登录")
        }
    }

    fun setUnreadPmCount(count: Int, expectedSessionGeneration: Long) {
        accountCoordinator.setUnreadPmCount(count, expectedSessionGeneration)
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
            val rec = recordVisit(detail, existingBookmark, existingAuthor, now)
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
        historyToSave?.let(localRecords::saveHistory)
        bookmarksToSave?.let(localRecords::saveBookmarks)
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
            localRecords.saveBookmarks(updated)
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
                onPersist = localRecords::saveBookmarks,
                delayMs = 250L
            )
        }
    }

    fun removeBookmark(topicId: Int) {
        val updated = _state.value.bookmarks.filterNot { it.topicId == topicId }
        localRecords.saveBookmarks(updated)
        _state.update { it.copy(bookmarks = updated, snackMessage = "已取消收藏") }
    }

    fun clearHistory() {
        localRecords.saveHistory(emptyList())
        _state.update { it.copy(history = emptyList(), snackMessage = "已清空看帖足迹") }
    }

    fun toggleVideoBookmark(detail: VideoDetail) {
        val cleanId = detail.videoId.trim()
        if (cleanId.isEmpty()) return
        val currentState = _state.value
        val exists = currentState.videoBookmarks.any { it.videoId == cleanId }
        if (exists) {
            removeVideoBookmark(cleanId)
        } else {
            val rec = SavedVideoRecord(
                videoId = cleanId,
                code = detail.code,
                title = detail.title.ifBlank { cleanId },
                coverUrl = detail.coverUrl,
                releaseDate = detail.releaseDate,
                score = detail.score,
                updatedAt = System.currentTimeMillis()
            )
            val updated = listOf(rec) + currentState.videoBookmarks.filterNot { it.videoId == cleanId }
            localRecords.saveVideoBookmarks(updated)
            _state.update { it.copy(videoBookmarks = updated, snackMessage = "已收藏影片") }
        }
    }

    fun removeVideoBookmark(videoId: String) {
        val updated = _state.value.videoBookmarks.filterNot { it.videoId == videoId }
        localRecords.saveVideoBookmarks(updated)
        _state.update { it.copy(videoBookmarks = updated, snackMessage = "已取消收藏影片") }
    }

    fun recordVideoHistory(detail: VideoDetail) {
        val cleanId = detail.videoId.trim()
        if (cleanId.isEmpty()) return
        val now = System.currentTimeMillis()
        var historyToSave: List<SavedVideoRecord>? = null
        var bookmarksToSave: List<SavedVideoRecord>? = null
        _state.update { s ->
            val rec = SavedVideoRecord(
                videoId = cleanId,
                code = detail.code,
                title = detail.title.ifBlank { cleanId },
                coverUrl = detail.coverUrl,
                releaseDate = detail.releaseDate,
                score = detail.score,
                updatedAt = now
            )
            val nextHistory = (listOf(rec) + s.videoHistory.filterNot { it.videoId == cleanId }).take(100)
            historyToSave = nextHistory

            val hasBookmark = s.videoBookmarks.any { it.videoId == cleanId }
            val nextBookmarks = if (hasBookmark) {
                s.videoBookmarks.map { bm ->
                    if (bm.videoId == cleanId) {
                        bm.copy(
                            code = detail.code.ifBlank { bm.code },
                            title = detail.title.ifBlank { bm.title },
                            coverUrl = detail.coverUrl.ifBlank { bm.coverUrl },
                            releaseDate = detail.releaseDate.ifBlank { bm.releaseDate },
                            score = detail.score.ifBlank { bm.score }
                        )
                    } else {
                        bm
                    }
                }.also { bookmarksToSave = it }
            } else {
                s.videoBookmarks
            }

            s.copy(videoHistory = nextHistory, videoBookmarks = nextBookmarks)
        }
        historyToSave?.let(localRecords::saveVideoHistory)
        bookmarksToSave?.let(localRecords::saveVideoBookmarks)
    }

    fun clearVideoHistory() {
        localRecords.saveVideoHistory(emptyList())
        _state.update { it.copy(videoHistory = emptyList(), snackMessage = "已清空影片浏览足迹") }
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
            SessionRefreshEvent(refreshFeedOrTopic = true, refreshAccount = false, refreshPm = true, siteChanged = true)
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
            SessionRefreshEvent(refreshFeedOrTopic = true, refreshAccount = false, refreshPm = true, siteChanged = true)
        )
    }

    fun toggleTextOnlyMode(enabled: Boolean) {
        sessionStore.textOnlyMode = enabled
        _state.update { it.copy(textOnlyMode = enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        sessionStore.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun exportLocalBackupJson(): String {
        val current = _state.value
        val snapshot = LocalBackupSnapshot(
            exportedAt = System.currentTimeMillis(),
            topicBookmarks = current.bookmarks,
            topicHistory = current.history,
            videoBookmarks = current.videoBookmarks,
            videoHistory = current.videoHistory,
            catalogSearchHistory = sessionStore.loadCatalogSearchHistory(),
            blockedAuthors = current.blockedAuthors
        )
        return encodeLocalBackup(snapshot)
    }

    suspend fun importLocalBackupJson(raw: String): Result<String> {
        val owner = sessionStore.blockOwner
        val decoded = decodeLocalBackup(raw).getOrElse { return Result.failure(it) }
        return try {
            localRecords.importBackup {
                check(owner == sessionStore.blockOwner) { "帐号已变化，请重新导入" }
                val current = _state.value
                val before = LocalBackupSnapshot(
                    topicBookmarks = current.bookmarks,
                    topicHistory = current.history,
                    videoBookmarks = current.videoBookmarks,
                    videoHistory = current.videoHistory,
                    catalogSearchHistory = sessionStore.loadCatalogSearchHistory(),
                    blockedAuthors = current.blockedAuthors
                )
                val merged = mergeBackupSnapshots(before, decoded)
                val local = sessionStore.importedBlocks(owner) + decoded.blockedAuthors
                check(sessionStore.commitBackup(merged, owner, local)) { "备份写入失败，请检查可用空间" }
                withContext(Dispatchers.Main.immediate) {
                    _state.update { latest ->
                        // Keep edits made while the disk commit was in flight.
                        val unchanged = latest.bookmarks === current.bookmarks &&
                            latest.history === current.history && latest.videoBookmarks === current.videoBookmarks &&
                            latest.videoHistory === current.videoHistory && latest.blockedAuthors === current.blockedAuthors
                        val result = if (unchanged) merged else mergeBackupSnapshots(
                            before.copy(
                                topicBookmarks = latest.bookmarks,
                                topicHistory = latest.history,
                                videoBookmarks = latest.videoBookmarks,
                                videoHistory = latest.videoHistory,
                                blockedAuthors = latest.blockedAuthors
                            ), decoded
                        )
                        latest.copy(
                            bookmarks = result.topicBookmarks,
                            history = result.topicHistory,
                            videoBookmarks = result.videoBookmarks,
                            videoHistory = result.videoHistory,
                            blockedAuthors = if (owner == sessionStore.blockOwner) result.blockedAuthors else latest.blockedAuthors
                        )
                    }
                    val after = _state.value
                    if (after.bookmarks != merged.topicBookmarks) localRecords.saveBookmarks(after.bookmarks)
                    if (after.history != merged.topicHistory) localRecords.saveHistory(after.history)
                    if (after.videoBookmarks != merged.videoBookmarks) localRecords.saveVideoBookmarks(after.videoBookmarks)
                    if (after.videoHistory != merged.videoHistory) localRecords.saveVideoHistory(after.videoHistory)
                }
                val added = merged.topicBookmarks.size + merged.videoBookmarks.size -
                    before.topicBookmarks.size - before.videoBookmarks.size
                Result.success("已合并恢复，新增收藏 $added 条")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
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
        val task = _state.value.webViewTask ?: return
        if (capturedAccountHtml == null) {
            finishWebViewTask(message, finalUrl, null)
            return
        }
        val mirror = sessionStore.mirrorHost
        val generation = currentSessionGeneration()
        scope.launch {
            val profile = withContext(Dispatchers.Default) {
                try {
                    parseCapturedAccountProfile(capturedAccountHtml, finalUrl ?: task.url, mirror)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // Fall back to the usual account refresh.
                }
            }
            if (_state.value.webViewTask !== task) return@launch
            if (currentSessionGeneration() != generation || sessionStore.mirrorHost != mirror) {
                _state.update { if (it.webViewTask === task) it.copy(webViewTask = null) else it }
                return@launch
            }
            finishWebViewTask(message, finalUrl, profile)
        }
    }

    private fun finishWebViewTask(message: String?, finalUrl: String?, immediateProfile: UserProfile?) {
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
            sessionStore.syncFromWebView()
            repository.onMirrorOrSessionChanged()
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
    val doc = Jsoup.parse(html)
    if (doc.selectFirst("#userinfo td") == null) return null
    return ForumParser.parseAccountProfile(doc, url).takeIf { it.loggedIn }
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
    private val restoreBlocks: (UserProfile) -> Set<String> = { emptySet() },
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
                    unreadPmCount = 0,
                    followedAuthors = emptySet(),
                    blockedAuthors = restoreBlocks(UserProfile())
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
                                unreadPmCount = if (clearUnread) 0 else s.unreadPmCount,
                                followedAuthors = if (identityChanged) emptySet() else s.followedAuthors,
                                blockedAuthors = if (identityChanged) restoreBlocks(profile) else s.blockedAuthors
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
                val identityChanged = hasAccountIdentityChanged(s.userProfile, profile)
                val clearUnread = clearUnreadBadge || identityChanged
                updateState(s).copy(
                    userProfile = profile,
                    accountAuthState = if (profile.loggedIn) AccountAuthState.LOGGED_IN else AccountAuthState.LOGGED_OUT,
                    accountFailureKind = null,
                    isLoadingAccount = false,
                    unreadPmCount = if (clearUnread) 0 else s.unreadPmCount,
                    followedAuthors = if (identityChanged) emptySet() else s.followedAuthors,
                    blockedAuthors = if (identityChanged) restoreBlocks(profile) else s.blockedAuthors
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

    fun setUnreadPmCount(count: Int, expectedSessionGen: Long) {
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


internal fun recordVisit(
    detail: TopicDetailPage,
    existingBookmark: SavedTopicRecord?,
    existingAuthor: String?,
    now: Long
): SavedTopicRecord {
    val resolvedAuthor = detail.opAuthor.ifBlank {
        existingAuthor ?: detail.posts.firstOrNull()?.author.orEmpty()
    }
    val isViewingLastPage = detail.currentPage >= detail.totalPages.coerceAtLeast(1)
    val knownTotalPages = if (isViewingLastPage) detail.totalPages.coerceAtLeast(1)
        else existingBookmark?.lastKnownTotalPages ?: detail.totalPages.coerceAtLeast(1)
    val knownPostCount = if (isViewingLastPage) {
        detail.posts.size
    } else {
        existingBookmark?.lastKnownPostCount ?: 0
    }
    val stillHasUpdate = !isViewingLastPage && existingBookmark?.hasUpdate == true

    return SavedTopicRecord(
        topicId = detail.topicId,
        boardId = detail.boardId,
        boardName = detail.boardName,
        title = detail.title,
        author = resolvedAuthor,
        lastPage = detail.currentPage,
        updatedAt = now,
        lastKnownTotalPages = knownTotalPages,
        lastKnownPostCount = knownPostCount,
        latestTotalPages = detail.totalPages.coerceAtLeast(1),
        latestPostCount = if (isViewingLastPage) detail.posts.size else existingBookmark?.latestPostCount ?: 0,
        hasUpdate = stillHasUpdate
    )
}
