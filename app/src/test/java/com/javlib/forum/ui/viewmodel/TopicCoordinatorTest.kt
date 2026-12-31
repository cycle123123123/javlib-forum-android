package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.network.SubmitPostResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class TopicCoordinatorTest {

    private fun topicDetail(topicId: Int, page: Int = 1) = TopicDetailPage(
        topicId = topicId,
        title = "Topic $topicId",
        boardId = 11,
        boardName = "一般话题",
        posts = emptyList(),
        currentPage = page,
        totalPages = 1,
        hasNextPage = false
    )

    @Test
    fun `pending writes suppress duplicate replies edits and deletions and allow retry`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<Unit>()
            var replies = 0
            var edits = 0
            var deletes = 0
            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { topicId, _, page -> topicDetail(topicId, page) },
                submitPublicPost = { _, topicId, _, _, _, edit ->
                    if (edit) edits++ else replies++
                    gate.await()
                    throw IOException("simulated write failure")
                },
                deletePublicPost = {
                    deletes++
                    gate.await()
                    throw IOException("simulated write failure")
                },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {}, onAddFollowedAuthor = {}, onSetBlockedAuthors = {},
                onCloudflare = {}, onLoginRequired = {}, onSnack = {}
            )
            repeat(2) {
                coordinator.submitReplyNative(100, 11, "title", "", "reply") {}
                coordinator.editPostNative(100, 11, "title", "post_5", "edit") {}
                coordinator.deletePostNative(100, 11, 1, "post_7") {}
            }
            assertEquals(listOf(1, 1, 1), listOf(replies, edits, deletes))
            gate.complete(Unit)
            coordinator.submitReplyNative(100, 11, "title", "", "reply") {}
            assertEquals(2, replies)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `submitReplyNative stale completion after close and reopen same topic does not fire callback or reload`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val submitGate = CompletableDeferred<SubmitPostResult>()
            var fetchCalls = 0
            var postCalls = 0
            var onSuccessCalls = 0
            var snackCalls = 0

            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { topicId, _, page ->
                    fetchCalls++
                    topicDetail(topicId, page)
                },
                submitPublicPost = { _, topicId, _, _, _, _ ->
                    postCalls++
                    submitGate.await()
                    SubmitPostResult(topicId = topicId, page = 2, postId = "999")
                },
                deletePublicPost = { false },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {},
                onAddFollowedAuthor = {},
                onSetBlockedAuthors = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snackCalls++ }
            )

            coordinator.openTopic(topicId = 100, boardId = 11, page = 1)
            assertEquals(1, fetchCalls)

            coordinator.submitReplyNative(
                topicId = 100,
                boardId = 11,
                topicTitle = "Re: Topic 100",
                jsPostId = "",
                bbcodeBody = "hello",
                onSuccess = { onSuccessCalls++ }
            )
            // User closes and reopens the SAME topicId while POST is in-flight
            coordinator.closeTopic()
            assertFalse(coordinator.uiState.value.isSubmittingReply)
            coordinator.openTopic(topicId = 100, boardId = 11, page = 1)
            assertEquals(2, fetchCalls)
            assertFalse(coordinator.uiState.value.isSubmittingReply)

            submitGate.complete(SubmitPostResult(topicId = 100, page = 2, postId = "999"))

            assertEquals(1, postCalls) // no POST retries
            assertEquals(0, onSuccessCalls)
            assertEquals(0, snackCalls)
            assertEquals(2, fetchCalls) // did not reload page 2 from stale reply
            assertFalse(coordinator.uiState.value.isSubmittingReply)
            assertNull(coordinator.uiState.value.replyError)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `editPostNative failure on stale generation does not set replyError on new topic`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val editGate = CompletableDeferred<Unit>()
            var postCalls = 0

            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { topicId, _, page -> topicDetail(topicId, page) },
                submitPublicPost = { _, _, _, _, _, _ ->
                    postCalls++
                    editGate.await()
                    throw IOException("edit failed")
                },
                deletePublicPost = { false },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {},
                onAddFollowedAuthor = {},
                onSetBlockedAuthors = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {}
            )

            coordinator.openTopic(topicId = 100, boardId = 11, page = 1)
            coordinator.editPostNative(100, 11, "T", "post_1", "body") {}
            coordinator.openTopic(topicId = 200, boardId = 11, page = 1)

            editGate.complete(Unit)

            assertEquals(1, postCalls) // no POST retries
            assertEquals(200, coordinator.uiState.value.openTopicDetail?.topicId)
            assertNull(coordinator.uiState.value.replyError)
            assertFalse(coordinator.uiState.value.isSubmittingReply)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePostNative stale completion after closeAllTopics does not invoke onTopicDeleted or closeTopic`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val deleteGate = CompletableDeferred<Boolean>()
            var deleteCalls = 0
            var topicDeletedCalls = 0

            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { topicId, _, page -> topicDetail(topicId, page) },
                submitPublicPost = { _, tid, _, _, _, _ -> SubmitPostResult(tid, 1, "") },
                deletePublicPost = {
                    deleteCalls++
                    deleteGate.await()
                },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {},
                onAddFollowedAuthor = {},
                onSetBlockedAuthors = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {}
            )

            coordinator.openTopic(topicId = 100, boardId = 11, page = 1)
            coordinator.deletePostNative(100, 11, 1, "post_1") { topicDeletedCalls++ }
            coordinator.closeAllTopics()

            deleteGate.complete(true)

            assertEquals(1, deleteCalls) // no POST retries
            assertEquals(0, topicDeletedCalls)
            assertNull(coordinator.uiState.value.openTopicDetail)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `submitReplyNative on active generation resets submitting, invokes onSuccess, and does not retry on failure`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var postCalls = 0
            var onSuccessCalls = 0
            var shouldFail = true

            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { topicId, _, page -> topicDetail(topicId, page) },
                submitPublicPost = { _, topicId, _, _, _, _ ->
                    postCalls++
                    if (shouldFail) throw IOException("post error")
                    SubmitPostResult(topicId, 2, "p1")
                },
                deletePublicPost = { false },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {},
                onAddFollowedAuthor = {},
                onSetBlockedAuthors = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {}
            )

            coordinator.openTopic(topicId = 100, boardId = 11, page = 1)
            coordinator.submitReplyNative(100, 11, "T", "", "body") { onSuccessCalls++ }
            assertEquals(1, postCalls)
            assertFalse(coordinator.uiState.value.isSubmittingReply)
            assertEquals("post error", coordinator.uiState.value.replyError)
            assertEquals(0, onSuccessCalls)

            shouldFail = false
            coordinator.submitReplyNative(100, 11, "T", "", "body") { onSuccessCalls++ }
            assertEquals(2, postCalls)
            assertFalse(coordinator.uiState.value.isSubmittingReply)
            assertNull(coordinator.uiState.value.replyError)
            assertEquals(1, onSuccessCalls)
            assertEquals(2, coordinator.uiState.value.openTopicDetail?.currentPage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun identityChangeUnlocksReplyWithoutApplyingOldSuccess() {
        var generation = 0L
        val gate = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val coordinator = TopicCoordinator(
                scope = scope,
                fetchTopicDetail = { id, _, page -> topicDetail(id, page) },
                submitPublicPost = { _, id, _, _, _, _ ->
                    gate.await()
                    SubmitPostResult(id, 2, "p1")
                },
                deletePublicPost = { false },
                followUser = { "" },
                blockUser = { emptySet() },
                onRecordHistory = {},
                onAddFollowedAuthor = {},
                onSetBlockedAuthors = {},
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {},
                getSessionGeneration = { generation }
            )
            coordinator.openTopic(100)
            var applied = false
            coordinator.submitReplyNative(100, 11, "T", "", "body") { applied = true }
            assertEquals(true, coordinator.uiState.value.isSubmittingReply)
            generation++
            coordinator.onSessionChanged()
            assertFalse(coordinator.uiState.value.isSubmittingReply)
            gate.complete(Unit)
            assertFalse(applied)
            assertFalse(coordinator.uiState.value.isSubmittingReply)
        } finally {
            scope.cancel()
        }
    }

}
