package com.javlib.forum.ui.screens

import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.data.model.VideoListPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogUiHelpersTest {

    @Test
    fun `formatVideoCodeLabel leaves unique codes untouched`() {
        val counts = mapOf("SSIS-001" to 1, "ABP-123" to 1)
        assertEquals("SSIS-001", formatVideoCodeLabel("SSIS-001", "javli1234", counts))
        assertEquals("", formatVideoCodeLabel("", "javli1234", counts))
    }

    @Test
    fun `formatVideoCodeLabel appends short videoId suffix for duplicate codes`() {
        val counts = mapOf("SSIS-001" to 2, "ABP-123" to 1)
        assertEquals("SSIS-001 · 5678", formatVideoCodeLabel("SSIS-001", "javli12345678", counts))
        assertEquals("SSIS-001 · ab", formatVideoCodeLabel("SSIS-001", "ab", counts))
        assertEquals("ABP-123", formatVideoCodeLabel("ABP-123", "javli9999", counts))
    }

    @Test
    fun `computeCatalogRank computes ranks for page 1 and full subsequent pages`() {
        val items = (1..20).map { i ->
            VideoItem(videoId = "v$i", code = "CODE-$i", title = "Title $i", coverUrl = "")
        }
        val page1 = VideoListPage(items = items, currentPage = 1, totalPages = 3, hasNextPage = true)
        assertEquals(1, computeCatalogRank(page1, 0))
        assertEquals(20, computeCatalogRank(page1, 19))
        assertNull(computeCatalogRank(page1, 20))

        val page2 = VideoListPage(items = items, currentPage = 2, totalPages = 3, hasNextPage = true)
        assertEquals(21, computeCatalogRank(page2, 0))
        assertEquals(40, computeCatalogRank(page2, 19))
    }

    @Test
    fun `computeCatalogRank omits ranks on partial last page`() {
        val items = (1..5).map { i ->
            VideoItem(videoId = "v$i", code = "CODE-$i", title = "Title $i", coverUrl = "")
        }
        val lastPage = VideoListPage(items = items, currentPage = 2, totalPages = 2, hasNextPage = false)
        assertNull(computeCatalogRank(lastPage, 0))
        assertNull(computeCatalogRank(lastPage, 4))
    }

    @Test
    fun `findHttpUrls parses plain and punctuated HTTP URLs cleanly`() {
        assertTrue(findHttpUrls("No links here").isEmpty())
        assertTrue(findHttpUrls("Broken https:// only").isEmpty())

        val text = "Download at https://example.com/file.mp4, or mirror (http://mirror.test/a?b=1)。谢谢！"
        val matches = findHttpUrls(text)
        assertEquals(2, matches.size)
        assertEquals("https://example.com/file.mp4", matches[0].second)
        assertEquals("https://example.com/file.mp4", text.substring(matches[0].first))
        assertEquals("http://mirror.test/a?b=1", matches[1].second)
        assertEquals("http://mirror.test/a?b=1", text.substring(matches[1].first))
    }
}
