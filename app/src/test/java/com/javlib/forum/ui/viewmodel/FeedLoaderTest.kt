package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.DefaultBoards
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.OriginUnavailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class FeedLoaderTest {
    private fun page(board: Int, number: Int = 1, title: String = "") =
        TopicListPage(board, title, emptyList(), number, number, false)

    @Test
    fun repeatedRefreshJoinsBothBootstrapPhasesAndRefreshesAgainAfterCompletion() = runBlocking {
        val state = MutableStateFlow(FeedUiState())
        val boardsReady = CompletableDeferred<Unit>()
        val topicsReady = CompletableDeferred<Unit>()
        var boards = 0
        var topics = 0
        val loader = FeedLoader(this, state, {
            boards++
            boardsReady.await()
            DefaultBoards
        }, { id, number, query ->
            topics++
            topicsReady.await()
            page(id, number, query)
        }, { fail() })
        loader.bootstrap()
        yield()
        loader.bootstrap()
        loader.load(11, 1, "  ")
        boardsReady.complete(Unit)
        yield()
        loader.load(11, 1, "")
        yield()
        assertEquals(1, boards)
        assertEquals(1, topics)
        assertTrue(state.value.isLoadingFeed)
        topicsReady.complete(Unit)
        yield()
        assertFalse(state.value.isLoadingFeed)
        loader.load(11, 1, "")
        yield()
        assertEquals(2, topics)
    }

    @Test
    fun changedBoardWinsEvenWhenCancelledIndexFinishesLate() = runBlocking {
        val state = MutableStateFlow(FeedUiState())
        val old = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val loader = FeedLoader(this, state, {
            withContext(NonCancellable) { old.await() }
            listOf(DefaultBoards.first())
        }, { id, _, _ -> calls.add(id); page(id) }, { fail() })
        loader.bootstrap()
        yield()
        state.value = state.value.copy(activeBoardId = 12)
        loader.load(12, 1, "")
        yield()
        old.complete(Unit)
        yield()
        assertEquals(listOf(12), calls)
        assertEquals(12, state.value.activeBoardId)
        assertEquals(12, state.value.topicListPage?.boardId)
    }

    @Test
    fun pageQueryAndExplicitInvalidationReplaceInFlightReads() = runBlocking {
        val state = MutableStateFlow(FeedUiState())
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val loader = FeedLoader(this, state, { DefaultBoards }, { id, number, query ->
            calls.add("$number/$query")
            withContext(NonCancellable) { gate.await() }
            page(id, number, query)
        }, { fail() })
        loader.load(11, 1, "a")
        yield()
        loader.load(11, 1, " a ")
        yield()
        loader.load(11, 2, "a")
        yield()
        loader.load(11, 2, "b")
        yield()
        loader.cancel()
        loader.load(11, 2, "b")
        yield()
        gate.complete(Unit)
        yield()
        assertEquals(listOf("1/a", "2/a", "2/b", "2/b"), calls)
        assertEquals(page(11, 2, "b"), state.value.topicListPage)
    }

    @Test
    fun failedReadCanBeRetriedAndChallengeDoesNotFallThrough() = runBlocking {
        val state = MutableStateFlow(FeedUiState())
        var attempt = 0
        var topics = 0
        val challenges = mutableListOf<String>()
        val loader = FeedLoader(this, state, {
            when (++attempt) {
                1 -> throw OriginUnavailableException("timeout")
                2 -> throw CloudflareChallengeException("verify")
                else -> error("malformed index")
            }
        }, { id, _, _ -> topics++; page(id) }, { challenges.add(it) })
        loader.bootstrap()
        yield()
        assertEquals("timeout", state.value.feedError)
        assertFalse(state.value.isLoadingFeed)
        loader.bootstrap()
        yield()
        assertEquals(listOf("verify"), challenges)
        assertEquals(0, topics)
        loader.bootstrap()
        yield()
        assertEquals(1, topics)
        assertNull(state.value.feedError)
    }

    @Test
    fun fallbackBoardReplacesTheDeduplicationKey() = runBlocking {
        val state = MutableStateFlow(FeedUiState())
        val ready = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val loader = FeedLoader(this, state, { DefaultBoards.filter { it.id == 12 } },
            { id, _, _ -> calls.add(id); ready.await(); page(id) }, { fail() })
        loader.bootstrap()
        yield()
        loader.load(12, 1, "")
        ready.complete(Unit)
        yield()
        assertEquals(listOf(12), calls)
        assertEquals(12, state.value.activeBoardId)
    }
}
