package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.DefaultBoards
import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import com.javlib.forum.data.network.SubmitPostResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MainTab { FORUM, SAVED, PM, ACCOUNT }
enum class SocialSubPage { FAV_USERS, SIGNATURE, BLACKLIST, COMMENTED }

data class FeedUiState(
    val activeTab: MainTab = MainTab.FORUM,
    val boards: List<ForumBoard> = DefaultBoards,
    val activeBoardId: Int = 11,
    val boardSearchQuery: String = "",
    val topicListPage: TopicListPage? = null,
    val isLoadingFeed: Boolean = false,
    val feedError: String? = null,
    val showComposeTopic: Boolean = false,
    val composeBoardId: Int = 11,
    val composeTitle: String = "",
    val composeBody: String = "",
    val isSubmittingCompose: Boolean = false,
    val composeError: String? = null
)

class FeedViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var bootstrapJob: Job? = null
    private var feedJob: Job? = null
    private var searchDebounceJob: Job? = null

    private val composeCoordinator = ComposeTopicCoordinator(
        scope = viewModelScope,
        state = _uiState,
        submitNewTopic = { boardId, title, bbcodeBody ->
            repository.submitPublicPost(
                boardId = boardId,
                topicId = 0,
                title = title,
                postText = bbcodeBody
            )
        },
        onRefreshAfterCreate = { gid ->
            if (_uiState.value.activeBoardId != gid) {
                selectBoard(gid)
            } else {
                loadBoardTopics(gid, 1)
            }
        },
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack
    )

    init {
        bootstrapBoardsAndFeed()
        appStateStore.loadAccountProfile()
    }

    fun bootstrapBoardsAndFeed() {
        bootstrapJob?.cancel()
        bootstrapJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFeed = true, feedError = null) }
            try {
                val boards = repository.fetchBoards()
                val currentId = _uiState.value.activeBoardId
                val preferredBoard = boards.find { it.id == currentId }
                    ?: boards.maxByOrNull { it.topicsCount.replace(",", "").toIntOrNull() ?: 0 }
                    ?: boards.firstOrNull()
                val targetGid = preferredBoard?.id ?: currentId
                _uiState.update {
                    it.copy(
                        boards = boards,
                        activeBoardId = targetGid
                    )
                }
                loadBoardTopics(boardId = targetGid, page = 1, titleQuery = "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update {
                    it.copy(
                        isLoadingFeed = false,
                        feedError = "触发 Cloudflare 安全验证，请在弹窗中完成验证"
                    )
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                loadBoardTopics(_uiState.value.activeBoardId, 1)
            }
        }
    }

    fun selectTab(tab: MainTab) {
        if (_uiState.value.showComposeTopic) {
            composeCoordinator.closeComposeTopic()
        }
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == MainTab.FORUM && _uiState.value.topicListPage == null) {
            loadBoardTopics(_uiState.value.activeBoardId, 1)
        }
    }

    fun selectBoard(boardId: Int, switchToForumTab: Boolean = false, page: Int = 1) {
        bootstrapJob?.cancel()
        searchDebounceJob?.cancel()
        _uiState.update {
            it.copy(
                activeBoardId = boardId,
                boardSearchQuery = "",
                topicListPage = it.topicListPage?.takeIf { existing -> existing.boardId == boardId },
                activeTab = if (switchToForumTab) MainTab.FORUM else it.activeTab
            )
        }
        loadBoardTopics(boardId = boardId, page = page.coerceAtLeast(1), titleQuery = "")
    }

    fun updateBoardSearch(query: String) {
        _uiState.update { it.copy(boardSearchQuery = query) }
        searchDebounceJob?.cancel()
        if (query.isEmpty()) {
            searchDebounceJob = viewModelScope.launch {
                delay(250L)
                loadBoardTopics(boardId = _uiState.value.activeBoardId, page = 1, titleQuery = "")
            }
        }
    }

    fun clearBoardSearch() {
        searchDebounceJob?.cancel()
        _uiState.update { it.copy(boardSearchQuery = "") }
        loadBoardTopics(boardId = _uiState.value.activeBoardId, page = 1, titleQuery = "")
    }

    fun submitBoardSearch() {
        searchDebounceJob?.cancel()
        val q = _uiState.value.boardSearchQuery.trim()
        if (q.isEmpty()) {
            clearBoardSearch()
            return
        }
        appStateStore.addSearchHistory(q)
        loadBoardTopics(
            boardId = _uiState.value.activeBoardId,
            page = 1,
            titleQuery = q
        )
    }

    fun removeSearchHistoryItem(query: String) {
        appStateStore.removeSearchHistoryItem(query)
    }

    fun clearSearchHistory() {
        appStateStore.clearSearchHistory()
    }

    fun loadBoardTopics(
        boardId: Int = _uiState.value.activeBoardId,
        page: Int = 1,
        titleQuery: String = _uiState.value.boardSearchQuery
    ) {
        feedJob?.cancel()
        feedJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingFeed = true, feedError = null) }
            try {
                val result = repository.fetchBoardTopics(boardId, page, titleQuery)
                _uiState.update {
                    it.copy(
                        topicListPage = result,
                        isLoadingFeed = false,
                        feedError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update {
                    it.copy(
                        isLoadingFeed = false,
                        feedError = "触发 Cloudflare 安全验证，请在弹窗中完成验证"
                    )
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingFeed = false,
                        feedError = e.message ?: "加载帖子列表失败"
                    )
                }
            }
        }
    }

    fun clearSearchDraft() {
        _uiState.update { it.copy(boardSearchQuery = "") }
    }

    fun openComposeTopic() {
        composeCoordinator.openComposeTopic(_uiState.value.activeBoardId)
    }

    fun closeComposeTopic() {
        composeCoordinator.closeComposeTopic()
    }

    fun setComposeBoardId(gid: Int) {
        composeCoordinator.setComposeBoardId(gid)
    }

    fun updateComposeTitle(title: String) {
        composeCoordinator.updateComposeTitle(title)
    }

    fun updateComposeBody(body: String) {
        composeCoordinator.updateComposeBody(body)
    }

    fun submitNewTopicNative(
        onOpenCreatedTopic: (Int, Int, Int) -> Unit
    ) {
        composeCoordinator.submitNewTopicNative(onOpenCreatedTopic)
    }
}

internal class ComposeTopicCoordinator(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<FeedUiState>,
    private val submitNewTopic: suspend (boardId: Int, title: String, bbcodeBody: String) -> SubmitPostResult,
    private val onRefreshAfterCreate: (Int) -> Unit,
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit
) {
    private data class ComposeSubmission(
        val boardId: Int,
        val title: String,
        val body: String,
        val generation: Long
    )

    private val lock = Any()
    private var composeGeneration: Long = 0L
    private var hasPendingPost = false

    fun openComposeTopic(activeBoardId: Int) {
        val targetGid = if (activeBoardId == 10) 11 else activeBoardId
        synchronized(lock) {
            if (state.value.showComposeTopic) return
            composeGeneration++
            state.update {
                it.copy(
                    showComposeTopic = true,
                    composeBoardId = targetGid,
                    composeTitle = "",
                    composeBody = "",
                    isSubmittingCompose = false,
                    composeError = null
                )
            }
        }
    }

    fun closeComposeTopic() {
        synchronized(lock) {
            composeGeneration++
            state.update {
                it.copy(
                    showComposeTopic = false,
                    composeTitle = "",
                    composeBody = "",
                    isSubmittingCompose = false,
                    composeError = null
                )
            }
        }
    }

    fun setComposeBoardId(gid: Int) {
        synchronized(lock) {
            if (!state.value.showComposeTopic || state.value.isSubmittingCompose) return
            state.update { it.copy(composeBoardId = gid, composeError = null) }
        }
    }

    fun updateComposeTitle(title: String) {
        if (title.length > MAX_TITLE_LENGTH) return
        synchronized(lock) {
            if (!state.value.showComposeTopic || state.value.isSubmittingCompose) return
            state.update { it.copy(composeTitle = title, composeError = null) }
        }
    }

    fun updateComposeBody(body: String) {
        if (body.length > MAX_BODY_LENGTH) return
        synchronized(lock) {
            if (!state.value.showComposeTopic || state.value.isSubmittingCompose) return
            state.update { it.copy(composeBody = body, composeError = null) }
        }
    }

    fun submitNewTopicNative(
        onOpenCreatedTopic: (Int, Int, Int) -> Unit
    ) {
        val submission = synchronized(lock) {
            val current = state.value
            if (!current.showComposeTopic || current.isSubmittingCompose) return@synchronized null
            if (hasPendingPost) {
                state.update { it.copy(composeError = "上一条发布请求仍在处理，请稍后再发布") }
                return@synchronized null
            }
            val trimmedTitle = current.composeTitle.trim().take(MAX_TITLE_LENGTH)
            val trimmedBody = current.composeBody.trim()
            if (trimmedTitle.isEmpty() || trimmedBody.isEmpty()) {
                state.update { it.copy(composeError = "标题和正文不能为空") }
                return@synchronized null
            }
            val claimed = ComposeSubmission(
                boardId = current.composeBoardId,
                title = trimmedTitle,
                body = trimmedBody,
                generation = composeGeneration
            )
            hasPendingPost = true
            state.update {
                it.copy(
                    isSubmittingCompose = true,
                    composeError = null
                )
            }
            claimed
        } ?: return

        scope.launch {
            try {
                val res = submitNewTopic(submission.boardId, submission.title, submission.body)
                val applied = synchronized(lock) {
                    if (composeGeneration != submission.generation) return@synchronized false
                    composeGeneration++
                    state.update {
                        it.copy(
                            showComposeTopic = false,
                            composeTitle = "",
                            composeBody = "",
                            isSubmittingCompose = false,
                            composeError = null
                        )
                    }
                    true
                }
                if (!applied) return@launch
                onRefreshAfterCreate(submission.boardId)
                onSnack("新主题已发布")
                if (res.topicId > 0) {
                    onOpenCreatedTopic(res.topicId, submission.boardId, res.page)
                }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (composeGeneration == submission.generation) {
                        state.update { it.copy(isSubmittingCompose = false) }
                    }
                }
                throw e
            } catch (e: CloudflareChallengeException) {
                val applied = synchronized(lock) {
                    if (composeGeneration != submission.generation) return@synchronized false
                    state.update {
                        it.copy(
                            isSubmittingCompose = false,
                            composeError = "触发 Cloudflare 安全验证，请在弹窗中完成验证；草稿已保留，验证后可重试"
                        )
                    }
                    true
                }
                if (applied) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                val applied = synchronized(lock) {
                    if (composeGeneration != submission.generation) return@synchronized false
                    state.update {
                        it.copy(
                            isSubmittingCompose = false,
                            composeError = "登录已失效，请重新登录后重试；草稿已保留"
                        )
                    }
                    true
                }
                if (applied) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                val msg = e.message ?: "发布失败"
                val applied = synchronized(lock) {
                    if (composeGeneration != submission.generation) return@synchronized false
                    state.update {
                        it.copy(
                            isSubmittingCompose = false,
                            composeError = msg
                        )
                    }
                    true
                }
                if (applied) {
                    onSnack(msg)
                }
            } finally {
                synchronized(lock) {
                    hasPendingPost = false
                }
            }
        }
    }

    companion object {
        const val MAX_TITLE_LENGTH = 60
        const val MAX_BODY_LENGTH = 18000
    }
}
