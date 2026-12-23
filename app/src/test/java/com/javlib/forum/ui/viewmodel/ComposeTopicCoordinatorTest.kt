package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import com.javlib.forum.data.network.SubmitPostResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.CoroutineContext

class ComposeTopicCoordinatorTest {

    private class ManualDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runPending() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    @Test
    fun `rapid duplicate submit claims submitting before launch and sends only once`() = runBlocking {
        val dispatcher = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val state = MutableStateFlow(FeedUiState())
            val gate = CompletableDeferred<SubmitPostResult>()
            var postCalls = 0
            var refreshBoard = -1
            var opened: Triple<Int, Int, Int>? = null
            val snacks = mutableListOf<String>()

            val coordinator = ComposeTopicCoordinator(
                scope = scope,
                state = state,
                submitNewTopic = { _, _, _ ->
                    postCalls++
                    gate.await()
                },
                onRefreshAfterCreate = { refreshBoard = it },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.openComposeTopic(activeBoardId = 11)
            coordinator.updateComposeTitle("  Hello Title  ")
            coordinator.updateComposeBody("  Hello Body  ")

            coordinator.submitNewTopicNative { tid, bid, page -> opened = Triple(tid, bid, page) }
            // Must already be claimed before the launched coroutine even runs
            assertTrue(state.value.isSubmittingCompose)
            assertEquals(0, postCalls)

            // Duplicate taps before dispatch and while in-flight
            coordinator.submitNewTopicNative { _, _, _ -> }
            dispatcher.runPending()
            assertEquals(1, postCalls)
            coordinator.submitNewTopicNative { _, _, _ -> }
            dispatcher.runPending()
            assertEquals(1, postCalls)

            // Draft edits ignored while submitting
            coordinator.updateComposeTitle("Mutated")
            assertEquals("  Hello Title  ", state.value.composeTitle)

            gate.complete(SubmitPostResult(topicId = 777, page = 1, postId = "10"))
            dispatcher.runPending()

            assertFalse(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals("", state.value.composeTitle)
            assertEquals("", state.value.composeBody)
            assertNull(state.value.composeError)
            assertEquals(11, refreshBoard)
            assertEquals(Triple(777, 11, 1), opened)
            assertEquals(listOf("新主题已发布"), snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `network failure preserves draft without auto retry and succeeds on manual retry`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(FeedUiState())
            var postCalls = 0
            var shouldFail = true
            var openedTopicId = -1
            val snacks = mutableListOf<String>()

            val coordinator = ComposeTopicCoordinator(
                scope = scope,
                state = state,
                submitNewTopic = { _, _, _ ->
                    postCalls++
                    if (shouldFail) throw IOException("network timeout")
                    SubmitPostResult(topicId = 888, page = 1, postId = "20")
                },
                onRefreshAfterCreate = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.openComposeTopic(activeBoardId = 12)
            coordinator.updateComposeTitle("Keep Title")
            coordinator.updateComposeBody("Keep Body")
            coordinator.submitNewTopicNative { tid, _, _ -> openedTopicId = tid }

            assertEquals(1, postCalls)
            assertTrue(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals(12, state.value.composeBoardId)
            assertEquals("Keep Title", state.value.composeTitle)
            assertEquals("Keep Body", state.value.composeBody)
            assertEquals("network timeout", state.value.composeError)
            assertEquals(-1, openedTopicId)

            shouldFail = false
            coordinator.submitNewTopicNative { tid, _, _ -> openedTopicId = tid }

            assertEquals(2, postCalls)
            assertFalse(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals("", state.value.composeTitle)
            assertEquals("", state.value.composeBody)
            assertNull(state.value.composeError)
            assertEquals(888, openedTopicId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cloudflare challenge and login required preserve draft and trigger respective modals`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(FeedUiState())
            var postCalls = 0
            var cfUrl: String? = null
            var loginCalls = 0
            var nextError: Exception = CloudflareChallengeException("https://example.com/publicgroup.php?id=11")

            val coordinator = ComposeTopicCoordinator(
                scope = scope,
                state = state,
                submitNewTopic = { _, _, _ ->
                    postCalls++
                    throw nextError
                },
                onRefreshAfterCreate = {},
                onCloudflare = { cfUrl = it },
                onLoginRequired = { loginCalls++ },
                onSnack = {}
            )

            coordinator.openComposeTopic(activeBoardId = 11)
            coordinator.updateComposeTitle("Draft Title")
            coordinator.updateComposeBody("Draft Body")
            coordinator.submitNewTopicNative { _, _, _ -> }

            assertEquals(1, postCalls)
            assertTrue(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals("Draft Title", state.value.composeTitle)
            assertEquals("Draft Body", state.value.composeBody)
            assertEquals("https://example.com/publicgroup.php?id=11", cfUrl)
            assertEquals(0, loginCalls)
            assertTrue(state.value.composeError!!.contains("Cloudflare"))

            nextError = LoginRequiredException("https://example.com/myaccount.php")
            coordinator.submitNewTopicNative { _, _, _ -> }

            assertEquals(2, postCalls)
            assertTrue(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals("Draft Title", state.value.composeTitle)
            assertEquals("Draft Body", state.value.composeBody)
            assertEquals(1, loginCalls)
            assertTrue(state.value.composeError!!.contains("登录"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reopened draft can be published only after previous request finishes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(FeedUiState())
            val firstGate = CompletableDeferred<SubmitPostResult>()
            var postCalls = 0
            var refreshCalls = 0
            var openCalls = 0
            var snackCalls = 0

            val coordinator = ComposeTopicCoordinator(
                scope = scope,
                state = state,
                submitNewTopic = { _, title, _ ->
                    postCalls++
                    if (title == "Old Draft") firstGate.await()
                    else SubmitPostResult(topicId = 999, page = 1, postId = "30")
                },
                onRefreshAfterCreate = { refreshCalls++ },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snackCalls++ }
            )

            coordinator.openComposeTopic(activeBoardId = 11)
            coordinator.updateComposeTitle("Old Draft")
            coordinator.updateComposeBody("Old Body")
            coordinator.submitNewTopicNative { _, _, _ -> openCalls++ }
            assertTrue(state.value.isSubmittingCompose)

            // Explicit cancel discards old draft and closes compose
            coordinator.closeComposeTopic()
            assertFalse(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals("", state.value.composeTitle)
            assertEquals("", state.value.composeBody)

            // Reopen and write a new draft while old POST is still in-flight
            coordinator.openComposeTopic(activeBoardId = 12)
            coordinator.updateComposeTitle("New Draft")
            coordinator.updateComposeBody("New Body")
            coordinator.submitNewTopicNative { _, _, _ -> openCalls++ }
            assertEquals(1, postCalls)
            val pendingError = state.value.composeError
            assertEquals("上一条发布请求仍在处理，请稍后再发布", pendingError)

            // Stale success arrives -> must NOT close/clear/navigate/refresh/snack
            firstGate.complete(SubmitPostResult(topicId = 111, page = 1, postId = "1"))

            assertEquals(1, postCalls)
            assertTrue(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals(12, state.value.composeBoardId)
            assertEquals("New Draft", state.value.composeTitle)
            assertEquals("New Body", state.value.composeBody)
            assertEquals(pendingError, state.value.composeError)
            assertEquals(0, refreshCalls)
            assertEquals(0, openCalls)
            assertEquals(0, snackCalls)

            coordinator.submitNewTopicNative { _, _, _ -> openCalls++ }
            assertEquals(2, postCalls)
            assertEquals(1, openCalls)
            assertFalse(state.value.showComposeTopic)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale failure after in-flight cancel and reopen does not set error or trigger callbacks`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(FeedUiState())
            val firstGate = CompletableDeferred<Unit>()
            var cfCalls = 0
            var loginCalls = 0
            var snackCalls = 0

            val coordinator = ComposeTopicCoordinator(
                scope = scope,
                state = state,
                submitNewTopic = { _, _, _ ->
                    firstGate.await()
                    throw LoginRequiredException("https://example.com/myaccount.php")
                },
                onRefreshAfterCreate = {},
                onCloudflare = { cfCalls++ },
                onLoginRequired = { loginCalls++ },
                onSnack = { snackCalls++ }
            )

            coordinator.openComposeTopic(activeBoardId = 11)
            coordinator.updateComposeTitle("Old Draft")
            coordinator.updateComposeBody("Old Body")
            coordinator.submitNewTopicNative { _, _, _ -> }

            coordinator.closeComposeTopic()
            coordinator.openComposeTopic(activeBoardId = 13)
            coordinator.updateComposeTitle("New Draft")
            coordinator.updateComposeBody("New Body")

            firstGate.complete(Unit)

            assertTrue(state.value.showComposeTopic)
            assertFalse(state.value.isSubmittingCompose)
            assertEquals(13, state.value.composeBoardId)
            assertEquals("New Draft", state.value.composeTitle)
            assertEquals("New Body", state.value.composeBody)
            assertNull(state.value.composeError)
            assertEquals(0, cfCalls)
            assertEquals(0, loginCalls)
            assertEquals(0, snackCalls)
        } finally {
            scope.cancel()
        }
    }
}
