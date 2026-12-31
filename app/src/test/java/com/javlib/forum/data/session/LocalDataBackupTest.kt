package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDataBackupTest {

    @Test
    fun roundTripEncodesAndDecodesAllFields() {
        val original = LocalBackupSnapshot(
            version = 1,
            exportedAt = 1735689600000L,
            topicBookmarks = listOf(
                SavedTopicRecord(
                    topicId = 101,
                    boardId = 11,
                    boardName = "大众论坛",
                    title = "Topic A",
                    author = "alice",
                    lastPage = 3,
                    updatedAt = 1000L
                )
            ),
            topicHistory = listOf(
                SavedTopicRecord(
                    topicId = 202,
                    boardId = 12,
                    boardName = "讨论区",
                    title = "Topic B",
                    author = "bob",
                    lastPage = 1,
                    updatedAt = 2000L
                )
            ),
            videoBookmarks = listOf(
                SavedVideoRecord(
                    videoId = "javli1",
                    code = "ABC-001",
                    title = "Video 1",
                    coverUrl = "https://example.com/1.jpg",
                    releaseDate = "2026-01-01",
                    score = "8.8",
                    updatedAt = 3000L
                )
            ),
            videoHistory = listOf(
                SavedVideoRecord(
                    videoId = "javli2",
                    code = "XYZ-002",
                    title = "Video 2",
                    updatedAt = 4000L
                )
            ),
            catalogSearchHistory = listOf("ABC-001", "XYZ"),
            blockedAuthors = setOf("spammer1", "troll2")
        )

        val json = encodeLocalBackup(original)
        val decoded = decodeLocalBackup(json).getOrThrow()

        assertEquals(original, decoded)
    }

    @Test
    fun rejectsMalformedWrongFormatAndUnsupportedVersion() {
        assertTrue(decodeLocalBackup("").isFailure)
        assertTrue(decodeLocalBackup("{}").isFailure)
        assertTrue(decodeLocalBackup("""{"topicBookmarks":"oops"}""").isFailure)
        assertTrue(decodeLocalBackup(encodeLocalBackup(LocalBackupSnapshot())).isSuccess)
        assertTrue(decodeLocalBackup("{bad-json").isFailure)
        assertTrue(decodeLocalBackup("""{"format":"other-app","version":1}""").isFailure)
        assertTrue(decodeLocalBackup("""{"format":"javlib-forum-backup","version":99}""").isFailure)
    }

    @Test
    fun mergeDeduplicatesSortsAndCapsHistory() {
        val current = LocalBackupSnapshot(
            topicBookmarks = listOf(SavedTopicRecord(1, 11, "大众论坛", "Old 1", "", 1, 100L)),
            topicHistory = (1..95).map {
                SavedTopicRecord(it, 11, "大众论坛", "H$it", "", 1, it.toLong())
            },
            videoBookmarks = listOf(SavedVideoRecord("v1", "CODE-1", "Current V1", updatedAt = 100L)),
            videoHistory = listOf(SavedVideoRecord("v1", "CODE-1", "Older V1", updatedAt = 10L)),
            catalogSearchHistory = listOf("CODE-1", "CODE-2"),
            blockedAuthors = setOf("Spammer")
        )
        val incoming = LocalBackupSnapshot(
            topicBookmarks = listOf(
                SavedTopicRecord(1, 11, "大众论坛", "Dup 1", "", 2, 200L),
                SavedTopicRecord(2, 11, "大众论坛", "New 2", "", 1, 300L)
            ),
            topicHistory = (90..110).map {
                SavedTopicRecord(it, 11, "大众论坛", "NewH$it", "", 1, (it + 500).toLong())
            },
            videoBookmarks = listOf(
                SavedVideoRecord("v1", "CODE-1", "Dup V1", updatedAt = 200L),
                SavedVideoRecord("v2", "CODE-2", "New V2", updatedAt = 300L)
            ),
            videoHistory = listOf(SavedVideoRecord("v1", "CODE-1", "Newer V1", updatedAt = 999L)),
            catalogSearchHistory = (1..12).map { "code-$it" },
            blockedAuthors = setOf("spammer", "NewTroll")
        )

        val merged = mergeBackupSnapshots(current, incoming)

        assertEquals(listOf(1, 2), merged.topicBookmarks.map { it.topicId })
        assertEquals(100, merged.topicHistory.size)
        assertEquals(110, merged.topicHistory.first().topicId)
        assertEquals(listOf("v1", "v2"), merged.videoBookmarks.map { it.videoId })
        assertEquals("Newer V1", merged.videoHistory.first().title)
        assertEquals(10, merged.catalogSearchHistory.size)
        assertEquals(listOf("CODE-1", "CODE-2"), merged.catalogSearchHistory.take(2))
        assertEquals(setOf("Spammer", "NewTroll"), merged.blockedAuthors)
    }

    @Test
    fun rejectOversizedInputAndDamagedRecords() {
        assertEquals("abc", readBackupText("abc".byteInputStream(), 3))
        assertTrue(runCatching { readBackupText("abcd".byteInputStream(), 3) }.isFailure)
        assertTrue(decodeLocalBackup("""{"topicHistory":[{}]}""").isFailure)
        assertTrue(decodeLocalBackup("""{"blockedAuthors":["fixture"]}""").isSuccess)
    }

}
