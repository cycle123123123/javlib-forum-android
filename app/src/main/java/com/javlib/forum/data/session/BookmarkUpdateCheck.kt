package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.network.CloudflareChallengeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

internal data class BookmarkCheckResultEntry(
    val snapshot: SavedTopicRecord,
    val latestTotalPages: Int,
    val latestPostCount: Int,
    val hasNew: Boolean
)

internal data class BookmarkMergeResult(
    val bookmarks: List<SavedTopicRecord>,
    val foundUpdates: Int,
    val skippedStaleCount: Int
)

internal fun mergeBookmarkCheckResults(
    currentBookmarks: List<SavedTopicRecord>,
    resultsByTopicId: Map<Int, BookmarkCheckResultEntry>
): BookmarkMergeResult {
    var mergedNewCount = 0
    var skippedStaleCount = 0
    val merged = currentBookmarks.map { item ->
        val entry = resultsByTopicId[item.topicId]
        if (entry != null) {
            if (item == entry.snapshot) {
                if (entry.hasNew) mergedNewCount++
                item.copy(
                    latestTotalPages = entry.latestTotalPages,
                    latestPostCount = entry.latestPostCount,
                    hasUpdate = entry.hasNew || item.hasUpdate
                )
            } else {
                skippedStaleCount++
                item
            }
        } else {
            item
        }
    }
    return BookmarkMergeResult(
        bookmarks = merged,
        foundUpdates = mergedNewCount,
        skippedStaleCount = skippedStaleCount
    )
}

internal fun formatBookmarkCheckSummary(
    foundUpdates: Int,
    successCount: Int,
    failureCount: Int,
    limitedToFirst15: Boolean,
    skippedStaleCount: Int = 0
): String {
    if (successCount == 0 && failureCount > 0) {
        return if (limitedToFirst15) {
            "检查失败：$failureCount 篇收藏贴请求失败（仅检查前 15 篇）"
        } else {
            "检查失败：$failureCount 篇收藏贴请求失败"
        }
    }
    val hasPartialOrSkipped = limitedToFirst15 || failureCount > 0 || skippedStaleCount > 0
    val base = when {
        foundUpdates > 0 -> "检查完成：发现 $foundUpdates 篇收藏贴有新回复"
        hasPartialOrSkipped -> "检查完成：未发现新的收藏回复"
        else -> "检查完成：所有收藏贴均为最新"
    }
    val notes = buildList {
        if (failureCount > 0) add("成功 $successCount 篇，失败 $failureCount 篇")
        if (skippedStaleCount > 0) add("跳过 $skippedStaleCount 篇已变更项")
        if (limitedToFirst15) add("仅检查前 15 篇")
    }
    return if (notes.isEmpty()) base else "$base（${notes.joinToString("，")}）"
}

internal suspend fun runBookmarkUpdatesCheck(
    stateFlow: MutableStateFlow<AppSessionState>,
    generationCounter: AtomicLong,
    fetchDetail: suspend (SavedTopicRecord, Int) -> TopicDetailPage,
    onCloudflare: (String) -> Unit,
    onPersist: (List<SavedTopicRecord>) -> Unit,
    delayMs: Long = 250L
) {
    val gen = generationCounter.incrementAndGet()
    val snapshotBookmarks = stateFlow.value.bookmarks
    val targets = snapshotBookmarks.take(15)
    val limitedToFirst15 = snapshotBookmarks.size > 15
    if (targets.isEmpty()) return

    var successCount = 0
    var failureCount = 0
    val resultsByTopicId = HashMap<Int, BookmarkCheckResultEntry>(targets.size)

    stateFlow.update { s ->
        if (generationCounter.get() != gen) s
        else s.copy(isCheckingBookmarks = true, bookmarkCheckProgress = "0/${targets.size}")
    }

    try {
        for ((idx, rec) in targets.withIndex()) {
            if (generationCounter.get() != gen) return
            stateFlow.update { s ->
                if (generationCounter.get() != gen) s
                else s.copy(bookmarkCheckProgress = "${idx + 1}/${targets.size}")
            }
            val targetPage = rec.lastKnownTotalPages.coerceAtLeast(rec.lastPage)
            val detail = try {
                fetchDetail(rec, targetPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (generationCounter.get() == gen) {
                    stateFlow.update { s ->
                        if (generationCounter.get() != gen) s
                        else s.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "")
                    }
                    onCloudflare(e.targetUrl)
                }
                return
            } catch (_: Exception) {
                failureCount++
                continue
            }

            successCount++
            val newTotalPages = detail.totalPages.coerceAtLeast(1)
            val newPostCount = detail.posts.size
            val baseline = rec.lastKnownPostCount.takeIf { it > 0 }
                ?: rec.latestPostCount.takeIf { rec.latestTotalPages == rec.lastKnownTotalPages }
                ?: 0
            val hasNew = newTotalPages > rec.lastKnownTotalPages ||
                (newTotalPages == rec.lastKnownTotalPages && baseline > 0 && newPostCount > baseline)

            resultsByTopicId[rec.topicId] = BookmarkCheckResultEntry(
                snapshot = rec,
                latestTotalPages = newTotalPages,
                latestPostCount = newPostCount,
                hasNew = hasNew
            )
            if (idx < targets.lastIndex && delayMs > 0L) {
                delay(delayMs)
            }
        }

        var toSave: List<SavedTopicRecord>? = null
        stateFlow.update { s ->
            if (generationCounter.get() != gen) return@update s
            val mergeResult = mergeBookmarkCheckResults(s.bookmarks, resultsByTopicId)
            if (mergeResult.bookmarks != s.bookmarks) {
                toSave = mergeResult.bookmarks
            }
            s.copy(
                bookmarks = mergeResult.bookmarks,
                isCheckingBookmarks = false,
                bookmarkCheckProgress = "",
                snackMessage = formatBookmarkCheckSummary(
                    foundUpdates = mergeResult.foundUpdates,
                    successCount = successCount,
                    failureCount = failureCount,
                    limitedToFirst15 = limitedToFirst15,
                    skippedStaleCount = mergeResult.skippedStaleCount
                )
            )
        }
        if (generationCounter.get() == gen) {
            toSave?.let(onPersist)
        }
    } catch (e: CancellationException) {
        stateFlow.update { s ->
            if (generationCounter.get() != gen) s
            else s.copy(isCheckingBookmarks = false, bookmarkCheckProgress = "")
        }
        throw e
    }
}
