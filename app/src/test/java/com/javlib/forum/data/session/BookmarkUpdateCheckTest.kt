package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.ui.screens.openPage
import com.javlib.forum.data.model.TopicDetailPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class BookmarkUpdateCheckTest {

    private fun sampleBookmark(
        topicId: Int,
        lastPage: Int = 1,
        knownPages: Int = 1,
        knownPosts: Int = 5,
        hasUpdate: Boolean = false
    ) = SavedTopicRecord(
        topicId = topicId,
        boardId = 11,
        boardName = "一般话题",
        title = "Topic $topicId",
        author = "alice",
        lastPage = lastPage,
        updatedAt = 1000L,
        lastKnownTotalPages = knownPages,
        lastKnownPostCount = knownPosts,
        latestTotalPages = knownPages,
        latestPostCount = knownPosts,
        hasUpdate = hasUpdate
    )

    private fun sampleDetail(topicId: Int, totalPages: Int, postCount: Int) = TopicDetailPage(
        topicId = topicId,
        title = "Topic $topicId",
        boardId = 11,
        boardName = "一般话题",
        posts = List(postCount) { idx ->
            com.javlib.forum.data.model.ForumPost(
                id = "${topicId}_$idx",
                floor = idx + 1,
                author = "bob",
                authorUrl = "",
                flagCode = "",
                blocks = emptyList(),
                rawPlainText = "msg",
                signature = "",
                timestamp = ""
            )
        },
        currentPage = totalPages,
        totalPages = totalPages,
        hasNextPage = false
    )

    @Test
    fun `bookmark on earlier page uses first observed last page count for future checks`() = runBlocking {
        val bookmark = sampleBookmark(topicId = 1, knownPages = 3, knownPosts = 0)
        val state = MutableStateFlow(AppSessionState(bookmarks = listOf(bookmark)))
        val generation = AtomicLong()
        for (count in 3..4) {
            runBookmarkUpdatesCheck(
                stateFlow = state,
                generationCounter = generation,
                fetchDetail = { _, page ->
                    assertEquals(3, page)
                    sampleDetail(1, 3, count)
                },
                onCloudflare = { error("Unexpected challenge") },
                onPersist = {},
                delayMs = 0
            )
            val checked = state.value.bookmarks.single()
            assertEquals(1, checked.lastPage)
            assertEquals(count, checked.latestPostCount)
            assertEquals(count == 4, checked.hasUpdate)
        }
    }

    @Test
    fun `runBookmarkUpdatesCheck preserves concurrent reads and removals and only merges unchanged snapshots`() = runBlocking {
        val unchanged = sampleBookmark(topicId = 1, knownPages = 1, knownPosts = 5)
        val readWhileChecking = sampleBookmark(topicId = 2, knownPages = 1, knownPosts = 5)
        val removedWhileChecking = sampleBookmark(topicId = 3, knownPages = 1, knownPosts = 5)

        val stateFlow = MutableStateFlow(
            AppSessionState(bookmarks = listOf(unchanged, readWhileChecking, removedWhileChecking))
        )
        val gen = AtomicLong(0L)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var persisted: List<SavedTopicRecord>? = null

        val job = launch {
            runBookmarkUpdatesCheck(
                stateFlow = stateFlow,
                generationCounter = gen,
                fetchDetail = { rec, _ ->
                    if (rec.topicId == 2) {
                        started.complete(Unit)
                        gate.await()
                    }
                    sampleDetail(rec.topicId, totalPages = 2, postCount = 3)
                },
                onCloudflare = {},
                onPersist = { persisted = it },
                delayMs = 0L
            )
        }

        started.await()
        // Simulate user reading topic 2 and removing topic 3 while check is in-flight
        val updatedRead = readWhileChecking.copy(
            lastPage = 3,
            lastKnownTotalPages = 3,
            lastKnownPostCount = 8,
            latestTotalPages = 3,
            latestPostCount = 8,
            hasUpdate = false
        )
        stateFlow.value = stateFlow.value.copy(bookmarks = listOf(unchanged, updatedRead))
        gate.complete(Unit)
        job.join()

        val resultBookmarks = stateFlow.value.bookmarks
        assertEquals(2, resultBookmarks.size)
        // Topic 1 was unchanged -> merged with update
        assertTrue(resultBookmarks[0].hasUpdate)
        assertEquals(2, resultBookmarks[0].latestTotalPages)
        // Topic 2 was read while checking -> preserved, not overwritten by stale snapshot
        assertEquals(updatedRead, resultBookmarks[1])
        // Topic 3 was removed -> stays removed
        assertNull(resultBookmarks.find { it.topicId == 3 })
        assertEquals(resultBookmarks, persisted)
        assertEquals("检查完成：发现 1 篇收藏贴有新回复（跳过 1 篇已变更项）", stateFlow.value.snackMessage)
    }

    @Test
    fun `runBookmarkUpdatesCheck accurately counts successes, failures, and first-15 limit`() = runBlocking {
        val bookmarks = (1..18).map { sampleBookmark(topicId = it, knownPages = 1, knownPosts = 5) }
        val stateFlow = MutableStateFlow(AppSessionState(bookmarks = bookmarks))
        val gen = AtomicLong(0L)
        val fetchedIds = mutableListOf<Int>()

        runBookmarkUpdatesCheck(
            stateFlow = stateFlow,
            generationCounter = gen,
            fetchDetail = { rec, _ ->
                fetchedIds += rec.topicId
                when (rec.topicId) {
                    2, 5 -> throw IOException("network error")
                    1 -> sampleDetail(1, totalPages = 2, postCount = 1)
                    else -> sampleDetail(rec.topicId, totalPages = 1, postCount = 5)
                }
            },
            onCloudflare = {},
            onPersist = {},
            delayMs = 0L
        )

        assertEquals((1..15).toList(), fetchedIds)
        assertFalse(stateFlow.value.isCheckingBookmarks)
        assertEquals(
            "检查完成：发现 1 篇收藏贴有新回复（成功 13 篇，失败 2 篇，仅检查前 15 篇）",
            stateFlow.value.snackMessage
        )
    }

    @Test
    fun `stale cancelled bookmark check does not clobber newer check state`() = runBlocking {
        val bookmarks = listOf(sampleBookmark(topicId = 10, knownPages = 1, knownPosts = 5))
        val stateFlow = MutableStateFlow(AppSessionState(bookmarks = bookmarks))
        val gen = AtomicLong(0L)
        val firstStarted = CompletableDeferred<Unit>()
        val firstHold = CompletableDeferred<Unit>()

        val job1 = launch {
            runBookmarkUpdatesCheck(
                stateFlow = stateFlow,
                generationCounter = gen,
                fetchDetail = { rec, _ ->
                    firstStarted.complete(Unit)
                    firstHold.await()
                    sampleDetail(rec.topicId, totalPages = 2, postCount = 1)
                },
                onCloudflare = {},
                onPersist = {},
                delayMs = 0L
            )
        }
        firstStarted.await()

        val secondHold = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val job2 = launch {
            runBookmarkUpdatesCheck(
                stateFlow = stateFlow,
                generationCounter = gen,
                fetchDetail = { rec, _ ->
                    secondStarted.complete(Unit)
                    secondHold.await()
                    sampleDetail(rec.topicId, totalPages = 1, postCount = 5)
                },
                onCloudflare = {},
                onPersist = {},
                delayMs = 0L
            )
        }
        secondStarted.await()

        // Cancel job1 after job2 has already incremented generation and set isCheckingBookmarks = true
        job1.cancelAndJoin()
        assertTrue(stateFlow.value.isCheckingBookmarks)
        assertEquals("1/1", stateFlow.value.bookmarkCheckProgress)

        secondHold.complete(Unit)
        job2.join()
        assertFalse(stateFlow.value.isCheckingBookmarks)
        assertEquals("检查完成：所有收藏贴均为最新", stateFlow.value.snackMessage)
    }

    @Test
    fun `summary never claims all latest when limited, failed, or skipped stale entries`() = runBlocking {
        val limitedMsg = formatBookmarkCheckSummary(
            foundUpdates = 0,
            successCount = 15,
            failureCount = 0,
            limitedToFirst15 = true,
            skippedStaleCount = 0
        )
        assertFalse(limitedMsg.contains("所有收藏贴均为最新"))
        assertTrue(limitedMsg.contains("未发现新的收藏回复"))
        assertTrue(limitedMsg.contains("仅检查前 15 篇"))

        val failedMsg = formatBookmarkCheckSummary(
            foundUpdates = 0,
            successCount = 4,
            failureCount = 1,
            limitedToFirst15 = false,
            skippedStaleCount = 0
        )
        assertFalse(failedMsg.contains("所有收藏贴均为最新"))
        assertTrue(failedMsg.contains("未发现新的收藏回复"))
        assertTrue(failedMsg.contains("成功 4 篇，失败 1 篇"))

        // End-to-end skipped stale entry with 0 found updates
        val staleTarget = sampleBookmark(topicId = 7, knownPages = 1, knownPosts = 5)
        val stateFlow = MutableStateFlow(AppSessionState(bookmarks = listOf(staleTarget)))
        val gen = AtomicLong(0L)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        val job = launch {
            runBookmarkUpdatesCheck(
                stateFlow = stateFlow,
                generationCounter = gen,
                fetchDetail = { rec, _ ->
                    started.complete(Unit)
                    gate.await()
                    sampleDetail(rec.topicId, totalPages = 1, postCount = 5)
                },
                onCloudflare = {},
                onPersist = {},
                delayMs = 0L
            )
        }
        started.await()
        stateFlow.value = stateFlow.value.copy(
            bookmarks = listOf(staleTarget.copy(lastPage = 2, lastKnownTotalPages = 2))
        )
        gate.complete(Unit)
        job.join()

        val snack = stateFlow.value.snackMessage.orEmpty()
        assertFalse(snack.contains("所有收藏贴均为最新"))
        assertTrue(snack.contains("未发现新的收藏回复"))
        assertTrue(snack.contains("跳过 1 篇已变更项"))
    }

    @Test
    fun olderPageVisitDoesNotAcknowledgeNewLastPage() = runBlocking {
        val old = sampleBookmark(1, lastPage = 2, knownPages = 2, knownPosts = 10)
        val record = recordVisit(sampleDetail(1, 3, 10).copy(currentPage = 1), old, null, 2L)
        assertEquals(2, record.lastKnownTotalPages)
        assertEquals(10, record.lastKnownPostCount)
        val state = MutableStateFlow(AppSessionState(bookmarks = listOf(record)))
        runBookmarkUpdatesCheck(state, AtomicLong(), { _, page ->
            assertEquals(3, page)
            sampleDetail(1, 3, 1)
        }, {}, {})
        assertTrue(state.value.bookmarks.single().hasUpdate)
        val read = recordVisit(sampleDetail(1, 3, 1).copy(currentPage = 3), state.value.bookmarks.single(), null, 3L)
        assertFalse(read.hasUpdate)
        assertEquals(1, read.lastKnownPostCount)
    }


    @Test
    fun historyOpensDisplayedPageWhileBookmarkFollowsUpdates() {
        val row = sampleBookmark(1, lastPage = 1, hasUpdate = true).copy(latestTotalPages = 5)
        assertEquals(1, row.openPage(fromBookmarks = false))
        assertEquals(5, row.openPage(fromBookmarks = true))
    }

}
