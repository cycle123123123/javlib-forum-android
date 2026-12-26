package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ReadUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Main-thread only. Board discovery and its first page belong to the same request.
internal class FeedLoader(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<FeedUiState>,
    private val fetchBoards: suspend () -> List<ForumBoard>,
    private val fetchTopics: suspend (Int, Int, String) -> TopicListPage,
    private val onCloudflare: (String) -> Unit
) {
    private data class Request(val boardId: Int, val page: Int, val query: String)

    private var active: Request? = null
    private var job: Job? = null

    fun cancel() {
        job?.cancel()
        job = null
        active = null
    }

    fun bootstrap() = start(Request(state.value.activeBoardId, 1, ""), discoverBoards = true)

    fun load(boardId: Int, page: Int, query: String) =
        start(Request(boardId, page, query.trim()), discoverBoards = false)

    private fun start(request: Request, discoverBoards: Boolean) {
        if (job?.isActive == true && active == request) return
        cancel()
        active = request
        // Publish the job before the first state update can cause another UI event.
        val next = scope.launch(start = CoroutineStart.LAZY) {
            state.update { it.copy(isLoadingFeed = true, feedError = null) }
            try {
                val boards = if (discoverBoards) loadBoardsOrFallback() else null
                ensureActive()
                val target = if (boards == null) request else {
                    val preferred = boards.find { it.id == request.boardId }
                        ?: boards.maxByOrNull { it.topicsCount.replace(",", "").toIntOrNull() ?: 0 }
                    request.copy(boardId = preferred?.id ?: request.boardId).also { selected ->
                        active = selected
                        state.update { it.copy(boards = boards, activeBoardId = selected.boardId) }
                    }
                }
                ensureActive()
                val result = fetchTopics(target.boardId, target.page, target.query)
                ensureActive()
                state.update { it.copy(topicListPage = result, isLoadingFeed = false, feedError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                ensureActive()
                state.update {
                    it.copy(isLoadingFeed = false, feedError = "触发 Cloudflare 安全验证，请在弹窗中完成验证")
                }
                onCloudflare(e.targetUrl)
            } catch (e: Exception) {
                ensureActive()
                state.update { it.copy(isLoadingFeed = false, feedError = e.message ?: "加载帖子列表失败") }
            }
        }
        job = next
        next.start()
    }

    private suspend fun loadBoardsOrFallback(): List<ForumBoard>? = try {
        fetchBoards()
    } catch (e: CancellationException) {
        throw e
    } catch (e: CloudflareChallengeException) {
        throw e
    } catch (e: ReadUnavailableException) {
        throw e
    } catch (_: Exception) {
        // A malformed board index should not prevent loading the selected board directly.
        null
    }
}
