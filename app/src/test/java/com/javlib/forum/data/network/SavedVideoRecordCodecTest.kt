package com.javlib.forum.data.network

import com.javlib.forum.data.model.SavedVideoRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedVideoRecordCodecTest {

    @Test
    fun roundTripPreservesAllFields() {
        val original = listOf(
            SavedVideoRecord(
                videoId = "javli777",
                code = "ABC-123",
                title = "Test Video Title",
                coverUrl = "https://example.com/cover.jpg",
                releaseDate = "2026-01-15",
                score = "8.5",
                updatedAt = 1735689600000L
            ),
            SavedVideoRecord(
                videoId = "javli888",
                code = "XYZ-999",
                title = "Second Video",
                coverUrl = "",
                releaseDate = "",
                score = "",
                updatedAt = 0L
            )
        )

        val json = encodeVideoRecords(original)
        val decoded = decodeVideoRecords(json)

        assertEquals(original, decoded)
    }

    @Test
    fun filtersOutBlankVideoIdsOnEncodeAndDecode() {
        val encoded = encodeVideoRecords(
            listOf(
                SavedVideoRecord(videoId = "   ", code = "SKIP-1", title = "Skip"),
                SavedVideoRecord(videoId = "ok1", code = "OK-1", title = "Keep")
            )
        )
        val decodedEncoded = decodeVideoRecords(encoded)
        assertEquals(1, decodedEncoded.size)
        assertEquals("ok1", decodedEncoded.first().videoId)

        val rawWithBlank = """[{"videoId":"","code":"BAD"},{"videoId":"good1"}]"""
        val decodedRaw = decodeVideoRecords(rawWithBlank)
        assertEquals(1, decodedRaw.size)
        assertEquals("good1", decodedRaw.first().videoId)
        assertEquals("good1", decodedRaw.first().title)
    }

    @Test
    fun handlesMalformedAndEmptyJsonGracefully() {
        assertTrue(decodeVideoRecords(null).isEmpty())
        assertTrue(decodeVideoRecords("").isEmpty())
        assertTrue(decodeVideoRecords("   ").isEmpty())
        assertTrue(decodeVideoRecords("{not-valid-json").isEmpty())
    }
}
