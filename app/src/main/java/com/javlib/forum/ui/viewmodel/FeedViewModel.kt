package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.DefaultBoards
import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.network.CloudflareChallengeException
import kotlinx.coroutines.CancellationException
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
    val composeBoardId: Int = 11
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
        _uiState.update {
            it.copy(
                activeTab = tab,
                showComposeTopic = false
            )
        }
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
        val targetGid = if (_uiState.value.activeBoardId == 10) 11 else _uiState.value.activeBoardId
        _uiState.update { it.copy(showComposeTopic = true, composeBoardId = targetGid) }
    }

    fun closeComposeTopic() {
        _uiState.update { it.copy(showComposeTopic = false) }
    }

    fun setComposeBoardId(gid: Int) {
        _uiState.update { it.copy(composeBoardId = gid) }
    }

    fun submitNewTopicNative(
        gid: Int,
        title: String,
        bbcodeBody: String,
        onOpenCreatedTopic: (Int, Int, Int) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val res = repository.submitPublicPost(
                    boardId = gid,
                    topicId = 0,
                    title = title,
                    postText = bbcodeBody
                )
                closeComposeTopic()
                if (_uiState.value.activeBoardId != gid) {
                    selectBoard(gid)
                } else {
                    loadBoardTopics(gid, 1)
                }
                appStateStore.showSnack("新主题已发布")
                if (res.topicId > 0) {
                    onOpenCreatedTopic(res.topicId, gid, res.page)
                }
            } catch (e: CloudflareChallengeException) {
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                appStateStore.showSnack(e.message ?: "发布失败")
            }
        }
    }
}
