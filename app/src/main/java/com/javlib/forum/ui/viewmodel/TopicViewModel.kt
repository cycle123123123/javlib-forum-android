package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import com.javlib.forum.data.network.SubmitPostResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class TopicScrollTarget(
    val pageKey: String,
    val index: Int,
    val offset: Int,
    val token: Long
)

data class TopicUiState(
    val openTopicDetail: TopicDetailPage? = null,
    val currentTopicOpAuthor: String = "",
    val isLoadingTopic: Boolean = false,
    val isSubmittingReply: Boolean = false,
    val replyError: String? = null,
    val topicError: String? = null,
    val expandedHiddenKeys: Set<String> = emptySet(),
    val authorFilter: String? = null,
    val pendingScrollTarget: TopicScrollTarget? = null
)

class TopicViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val coordinator = TopicCoordinator(
        scope = viewModelScope,
        fetchTopicDetail = repository::fetchTopicDetail,
        submitPublicPost = { boardId, topicId, title, postText, postId, preservePostText ->
            repository.submitPublicPost(
                boardId = boardId,
                topicId = topicId,
                title = title,
                postText = postText,
                postId = postId,
                preservePostText = preservePostText
            )
        },
        deletePublicPost = repository::deletePublicPost,
        followUser = repository::followUser,
        blockUser = { username -> repository.blockUserByUsername(username).users.map { it.username }.toSet() },
        onRecordHistory = appStateStore::recordHistoryAndSyncBookmark,
        onAddFollowedAuthor = appStateStore::addFollowedAuthor,
        onSetBlockedAuthors = appStateStore::setBlockedAuthors,
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack,
        getSessionGeneration = appStateStore::currentSessionGeneration
    )

    val uiState: StateFlow<TopicUiState> = coordinator.uiState

    fun updateCurrentScrollPosition(pageKey: String, index: Int, offset: Int) =
        coordinator.updateCurrentScrollPosition(pageKey, index, offset)

    fun consumeScrollTarget(token: Long) = coordinator.consumeScrollTarget(token)

    fun openTopic(
        topicId: Int,
        boardId: Int = 11,
        page: Int = 1,
        fallbackBoardName: String = "大众论坛",
        pushToBackStack: Boolean = false
    ) = coordinator.openTopic(topicId, boardId, page, fallbackBoardName, pushToBackStack)

    fun refreshCurrentTopic() = coordinator.refreshCurrentTopic()

    fun setAuthorFilter(author: String?) = coordinator.setAuthorFilter(author)

    fun closeTopic() = coordinator.closeTopic()

    fun closeAllTopics() = coordinator.closeAllTopics()

    fun toggleHiddenBlock(key: String) = coordinator.toggleHiddenBlock(key)

    fun submitReplyNative(
        topicId: Int,
        boardId: Int,
        topicTitle: String,
        jsPostId: String,
        bbcodeBody: String,
        onSuccess: () -> Unit
    ) = coordinator.submitReplyNative(topicId, boardId, topicTitle, jsPostId, bbcodeBody, onSuccess)

    fun clearReplyError() = coordinator.clearReplyError()

    fun editPostNative(
        topicId: Int,
        boardId: Int,
        topicTitle: String,
        postId: String,
        bbcodeBody: String,
        onSuccess: () -> Unit
    ) = coordinator.editPostNative(topicId, boardId, topicTitle, postId, bbcodeBody, onSuccess)

    fun deletePostNative(
        topicId: Int,
        boardId: Int,
        page: Int,
        postId: String,
        onTopicDeleted: (Int) -> Unit
    ) = coordinator.deletePostNative(topicId, boardId, page, postId, onTopicDeleted)

    fun followUserFromPost(username: String) = coordinator.followUserFromPost(username)

    fun blockUserFromPost(username: String, onBlacklistUpdated: () -> Unit = {}) =
        coordinator.blockUserFromPost(username, onBlacklistUpdated)
}

internal class TopicCoordinator(
    private val scope: CoroutineScope,
    private val fetchTopicDetail: suspend (topicId: Int, boardId: Int, page: Int) -> TopicDetailPage,
    private val submitPublicPost: suspend (
        boardId: Int,
        topicId: Int,
        title: String,
        postText: String,
        postId: String,
        preservePostText: Boolean
    ) -> SubmitPostResult,
    private val deletePublicPost: suspend (postId: String) -> Boolean,
    private val followUser: suspend (username: String) -> String,
    private val blockUser: suspend (username: String) -> Set<String>,
    private val onRecordHistory: (TopicDetailPage) -> Unit,
    private val onAddFollowedAuthor: (String) -> Unit,
    private val onSetBlockedAuthors: (Set<String>) -> Unit,
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit,
    private val getSessionGeneration: () -> Long = { 0L }
) {
    private val _uiState = MutableStateFlow(TopicUiState())
    val uiState: StateFlow<TopicUiState> = _uiState.asStateFlow()

    private data class TopicHistoryEntry(
        val detail: TopicDetailPage,
        val opAuthor: String,
        val authorFilter: String?,
        val scrollIndex: Int,
        val scrollOffset: Int
    )

    private data class PostWrite(val session: Long, val topicId: Int, val postId: String, val action: String)

    private val pendingWrites = java.util.concurrent.ConcurrentHashMap.newKeySet<PostWrite>()

    private var topicJob: Job? = null
    private val pageGeneration = AtomicLong(0L)
    private val topicBackStack = ArrayDeque<TopicHistoryEntry>()
    private var currentScrollPageKey: String = ""
    private var currentScrollIndex: Int = 0
    private var currentScrollOffset: Int = 0
    private var scrollTokenSeq: Long = 0L

    fun updateCurrentScrollPosition(pageKey: String, index: Int, offset: Int) {
        if (_uiState.value.pendingScrollTarget?.pageKey == pageKey) return
        currentScrollPageKey = pageKey
        currentScrollIndex = index.coerceAtLeast(0)
        currentScrollOffset = offset.coerceAtLeast(0)
    }

    fun consumeScrollTarget(token: Long) {
        _uiState.update { state ->
            if (state.pendingScrollTarget?.token == token) {
                state.copy(pendingScrollTarget = null)
            } else {
                state
            }
        }
    }

    fun openTopic(
        topicId: Int,
        boardId: Int = 11,
        page: Int = 1,
        fallbackBoardName: String = "大众论坛",
        pushToBackStack: Boolean = false
    ) {
        topicJob?.cancel()
        val openGen = pageGeneration.incrementAndGet()
        val prevState = _uiState.value
        val prevDetail = prevState.openTopicDetail
        if (pushToBackStack) {
            if (prevDetail != null && prevDetail.topicId != topicId && prevDetail.posts.isNotEmpty()) {
                if (topicBackStack.size >= 10) {
                    topicBackStack.removeFirst()
                }
                val prevPageKey = "${prevDetail.topicId}_${prevDetail.currentPage}"
                val savedIndex = if (currentScrollPageKey == prevPageKey) currentScrollIndex else 0
                val savedOffset = if (currentScrollPageKey == prevPageKey) currentScrollOffset else 0
                topicBackStack.addLast(
                    TopicHistoryEntry(
                        detail = prevDetail,
                        opAuthor = prevState.currentTopicOpAuthor,
                        authorFilter = prevState.authorFilter,
                        scrollIndex = savedIndex,
                        scrollOffset = savedOffset
                    )
                )
            }
        } else if (prevDetail == null || prevDetail.topicId != topicId) {
            topicBackStack.clear()
        }
        val nextPageKey = "${topicId}_$page"
        if (currentScrollPageKey != nextPageKey) {
            currentScrollPageKey = ""
            currentScrollIndex = 0
            currentScrollOffset = 0
        }
        topicJob = scope.launch {
            _uiState.update { state ->
                if (pageGeneration.get() != openGen) return@update state
                val currentDetail = state.openTopicDetail?.takeIf { it.topicId == topicId }
                state.copy(
                    isLoadingTopic = true,
                    isSubmittingReply = false,
                    replyError = null,
                    topicError = null,
                    pendingScrollTarget = null,
                    currentTopicOpAuthor = if (currentDetail != null) state.currentTopicOpAuthor else "",
                    authorFilter = if (currentDetail != null) state.authorFilter else null,
                    openTopicDetail = currentDetail ?: TopicDetailPage(
                        topicId = topicId,
                        title = "加载中...",
                        boardId = boardId,
                        boardName = fallbackBoardName,
                        posts = emptyList(),
                        currentPage = page,
                        totalPages = page,
                        hasNextPage = false
                    )
                )
            }
            try {
                val detail = fetchTopicDetail(topicId, boardId, page)
                if (pageGeneration.get() != openGen) return@launch
                onRecordHistory(detail)
                _uiState.update {
                    if (pageGeneration.get() != openGen) return@update it
                    it.copy(
                        openTopicDetail = detail,
                        currentTopicOpAuthor = detail.opAuthor.ifBlank { it.currentTopicOpAuthor },
                        isLoadingTopic = false,
                        topicError = null
                    )
                }
                if (page > 1 && _uiState.value.currentTopicOpAuthor.isBlank()) {
                    loadTopicOpAuthor(topicId, boardId, openGen)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (pageGeneration.get() == openGen) {
                    _uiState.update {
                        if (pageGeneration.get() != openGen) it
                        else it.copy(isLoadingTopic = false, topicError = "需要通过 Cloudflare 验证")
                    }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                if (pageGeneration.get() == openGen) {
                    _uiState.update {
                        if (pageGeneration.get() != openGen) it
                        else it.copy(isLoadingTopic = false, topicError = e.message ?: "加载帖子失败")
                    }
                }
            }
        }
    }

    private suspend fun loadTopicOpAuthor(topicId: Int, boardId: Int, originGen: Long) {
        val author = try {
            fetchTopicDetail(topicId, boardId, 1).opAuthor
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (pageGeneration.get() != originGen) return
        _uiState.update {
            if (pageGeneration.get() == originGen && it.openTopicDetail?.topicId == topicId) {
                it.copy(currentTopicOpAuthor = author)
            } else {
                it
            }
        }
    }

    fun refreshCurrentTopic() {
        val current = _uiState.value.openTopicDetail ?: return
        openTopic(current.topicId, current.boardId, current.currentPage, current.boardName)
    }

    fun setAuthorFilter(author: String?) {
        _uiState.update { it.copy(authorFilter = author?.trim()?.ifBlank { null }) }
    }

    fun closeTopic() {
        topicJob?.cancel()
        pageGeneration.incrementAndGet()
        val previous = topicBackStack.removeLastOrNull()
        if (previous != null) {
            val restoredPageKey = "${previous.detail.topicId}_${previous.detail.currentPage}"
            currentScrollPageKey = restoredPageKey
            currentScrollIndex = previous.scrollIndex
            currentScrollOffset = previous.scrollOffset
            val target = TopicScrollTarget(
                pageKey = restoredPageKey,
                index = previous.scrollIndex,
                offset = previous.scrollOffset,
                token = ++scrollTokenSeq
            )
            _uiState.update {
                it.copy(
                    openTopicDetail = previous.detail,
                    currentTopicOpAuthor = previous.opAuthor,
                    isLoadingTopic = false,
                    isSubmittingReply = false,
                    topicError = null,
                    replyError = null,
                    authorFilter = previous.authorFilter,
                    pendingScrollTarget = target
                )
            }
        } else {
            currentScrollPageKey = ""
            currentScrollIndex = 0
            currentScrollOffset = 0
            _uiState.update {
                it.copy(
                    openTopicDetail = null,
                    currentTopicOpAuthor = "",
                    isLoadingTopic = false,
                    isSubmittingReply = false,
                    topicError = null,
                    replyError = null,
                    authorFilter = null,
                    pendingScrollTarget = null
                )
            }
        }
    }

    fun closeAllTopics() {
        topicJob?.cancel()
        pageGeneration.incrementAndGet()
        topicBackStack.clear()
        currentScrollPageKey = ""
        currentScrollIndex = 0
        currentScrollOffset = 0
        _uiState.update {
            it.copy(
                openTopicDetail = null,
                currentTopicOpAuthor = "",
                isLoadingTopic = false,
                isSubmittingReply = false,
                topicError = null,
                replyError = null,
                authorFilter = null,
                pendingScrollTarget = null
            )
        }
    }

    fun toggleHiddenBlock(key: String) {
        _uiState.update { state ->
            val updated = state.expandedHiddenKeys.toMutableSet()
            if (!updated.add(key)) updated.remove(key)
            state.copy(expandedHiddenKeys = updated)
        }
    }

    fun submitReplyNative(
        topicId: Int,
        boardId: Int,
        topicTitle: String,
        jsPostId: String,
        bbcodeBody: String,
        onSuccess: () -> Unit
    ) {
        if (bbcodeBody.isBlank()) {
            _uiState.update { it.copy(replyError = "回复内容不能为空") }
            return
        }
        val originGen = pageGeneration.get()
        val write = PostWrite(getSessionGeneration(), topicId, "", "submitReplyNative")
        if (!pendingWrites.add(write)) return
        fun isCurrent() = pageGeneration.get() == originGen && getSessionGeneration() == write.session
        scope.launch {
            if (!isCurrent()) return@launch
            _uiState.update {
                if (isCurrent()) it.copy(isSubmittingReply = true, replyError = null) else it
            }
            try {
                val res = submitPublicPost(
                    boardId,
                    topicId,
                    topicTitle,
                    bbcodeBody,
                    jsPostId,
                    false
                )
                if (!isCurrent()) return@launch
                _uiState.update {
                    if (isCurrent()) it.copy(isSubmittingReply = false, replyError = null) else it
                }
                onSnack("回复已发送")
                onSuccess()
                openTopic(res.topicId.takeIf { it > 0 } ?: topicId, boardId, res.page.takeIf { it > 0 } ?: 1)
            } catch (e: CancellationException) {
                if (isCurrent()) {
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false) else it
                    }
                }
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrent()) {
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false, replyError = "需要完成安全验证") else it
                    }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                if (isCurrent()) {
                    val msg = e.message ?: "发送回复失败"
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false, replyError = msg) else it
                    }
                    onSnack(msg)
                }
            }
        }.invokeOnCompletion { pendingWrites.remove(write) }
    }

    fun clearReplyError() {
        _uiState.update { it.copy(replyError = null) }
    }

    fun editPostNative(
        topicId: Int,
        boardId: Int,
        topicTitle: String,
        postId: String,
        bbcodeBody: String,
        onSuccess: () -> Unit
    ) {
        if (bbcodeBody.isBlank()) {
            _uiState.update { it.copy(replyError = "内容不能为空") }
            return
        }
        val originGen = pageGeneration.get()
        val write = PostWrite(getSessionGeneration(), topicId, postId.removePrefix("post_").trim(), "editPostNative")
        if (!pendingWrites.add(write)) return
        fun isCurrent() = pageGeneration.get() == originGen && getSessionGeneration() == write.session
        scope.launch {
            if (!isCurrent()) return@launch
            _uiState.update {
                if (isCurrent()) it.copy(isSubmittingReply = true, replyError = null) else it
            }
            try {
                val res = submitPublicPost(
                    boardId,
                    topicId,
                    topicTitle,
                    bbcodeBody,
                    postId.removePrefix("post_").trim(),
                    true
                )
                if (!isCurrent()) return@launch
                _uiState.update {
                    if (isCurrent()) it.copy(isSubmittingReply = false, replyError = null) else it
                }
                onSnack("已保存修改")
                onSuccess()
                openTopic(res.topicId.takeIf { it > 0 } ?: topicId, boardId, res.page.takeIf { it > 0 } ?: 1)
            } catch (e: CancellationException) {
                if (isCurrent()) {
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false) else it
                    }
                }
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrent()) {
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false, replyError = "需要完成安全验证") else it
                    }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                if (isCurrent()) {
                    val msg = e.message ?: "编辑失败"
                    _uiState.update {
                        if (isCurrent()) it.copy(isSubmittingReply = false, replyError = msg) else it
                    }
                    onSnack(msg)
                }
            }
        }.invokeOnCompletion { pendingWrites.remove(write) }
    }

    fun deletePostNative(
        topicId: Int,
        boardId: Int,
        page: Int,
        postId: String,
        onTopicDeleted: (Int) -> Unit
    ) {
        val originGen = pageGeneration.get()
        val write = PostWrite(getSessionGeneration(), topicId, postId.removePrefix("post_").trim(), "deletePostNative")
        if (!pendingWrites.add(write)) return
        fun isCurrent() = pageGeneration.get() == originGen && getSessionGeneration() == write.session
        scope.launch {
            if (!isCurrent()) return@launch
            try {
                val topicDeleted = deletePublicPost(postId)
                if (!isCurrent()) return@launch
                if (topicDeleted) {
                    closeTopic()
                    onSnack("主题已删除")
                    onTopicDeleted(boardId)
                } else {
                    onSnack("楼层已删除")
                    openTopic(topicId, boardId, page)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrent()) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                if (isCurrent()) {
                    onSnack(e.message ?: "删除失败")
                }
            }
        }.invokeOnCompletion { pendingWrites.remove(write) }
    }

    fun followUserFromPost(username: String) {
        if (username.isBlank()) return
        val session = getSessionGeneration()
        scope.launch {
            if (session != getSessionGeneration()) return@launch
            try {
                val msg = followUser(username)
                if (session != getSessionGeneration()) return@launch
                onAddFollowedAuthor(username)
                onSnack(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (session == getSessionGeneration()) onCloudflare(e.targetUrl)
            } catch (e: LoginRequiredException) {
                if (session == getSessionGeneration()) onLoginRequired()
            } catch (e: Exception) {
                if (session == getSessionGeneration()) onSnack(e.message ?: "关注失败")
            }
        }
    }

    fun blockUserFromPost(username: String, onBlacklistUpdated: () -> Unit = {}) {
        if (username.isBlank()) return
        val session = getSessionGeneration()
        scope.launch {
            if (session != getSessionGeneration()) return@launch
            try {
                val blocked = blockUser(username)
                if (session != getSessionGeneration()) return@launch
                onSetBlockedAuthors(blocked)
                onSnack("已拉黑 $username，其发言已折叠")
                onBlacklistUpdated()
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (session == getSessionGeneration()) onCloudflare(e.targetUrl)
            } catch (e: LoginRequiredException) {
                if (session == getSessionGeneration()) onLoginRequired()
            } catch (e: Exception) {
                if (session == getSessionGeneration()) onSnack("拉黑失败：${e.message}")
            }
        }
    }
}
