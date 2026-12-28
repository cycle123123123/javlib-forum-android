package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogViewModelLogicTest {
    @Test
    fun `same catalog destination gets independent saved UI state and back restores the originating entry`() {
        val list = CatalogSubListState(target = CatalogListTarget.Genre("g1", "剧情"))
        val nestedList = CatalogSubListState(target = list.target)
        val video = VideoDetailState(videoId = "javli001")
        val state = CatalogUiState().pushSubListState(list).pushVideoDetailState(video).pushSubListState(nestedList)

        assertEquals(3, setOf(list.entryId, video.entryId, nestedList.entryId).size)
        assertEquals(video.entryId, state.popTopOverlay().activeVideoDetail?.entryId)
        assertEquals(list.entryId, state.popTopOverlay().popTopOverlay().activeSubList?.entryId)
    }

    @Test
    fun `interleaved sub-list and video overlay stack pops in LIFO order`() {
        var state = CatalogUiState()
        assertNull(state.topOverlay)

        state = state.pushSubListState(
            CatalogSubListState(target = CatalogListTarget.Genre("g1", "剧情"))
        )
        assertEquals(CatalogOverlayKind.SUB_LIST, state.topOverlay)
        assertEquals(1, state.subListStack.size)

        state = state.pushVideoDetailState(VideoDetailState(videoId = "v1"))
        assertEquals(CatalogOverlayKind.VIDEO, state.topOverlay)
        assertEquals(1, state.videoDetailStack.size)

        state = state.pushSubListState(
            CatalogSubListState(target = CatalogListTarget.Star("s1", "Actress"))
        )
        assertEquals(CatalogOverlayKind.SUB_LIST, state.topOverlay)
        assertEquals(2, state.subListStack.size)

        state = state.popTopOverlay()
        assertEquals(CatalogOverlayKind.VIDEO, state.topOverlay)
        assertEquals(1, state.subListStack.size)
        assertEquals(1, state.videoDetailStack.size)

        state = state.popTopOverlay()
        assertEquals(CatalogOverlayKind.SUB_LIST, state.topOverlay)
        assertEquals(0, state.videoDetailStack.size)

        state = state.popTopOverlay()
        assertNull(state.topOverlay)
        assertTrue(state.subListStack.isEmpty())
    }

    @Test
    fun `replaceDirectDetail pops pending search sub-list and pushes parsed video detail`() {
        val searchState = CatalogUiState().pushSubListState(
            CatalogSubListState(target = CatalogListTarget.Search(CatalogSearchType.BY_ID, "SSIS-001"))
        )
        val detail = VideoDetail(
            videoId = "javli001",
            code = "SSIS-001",
            title = "Title",
            coverUrl = "https://pics.dmm.co.jp/a.jpg",
            releaseDate = "2024-01-01",
            lengthMinutes = "120",
            director = null,
            maker = null,
            label = null,
            score = "8.5",
            genres = emptyList(),
            cast = emptyList(),
            reviews = emptyList(),
            comments = emptyList()
        )
        val updated = searchState.replaceDirectDetail(detail)
        assertTrue(updated.subListStack.isEmpty())
        assertEquals(CatalogOverlayKind.VIDEO, updated.topOverlay)
        assertEquals("javli001", updated.activeVideoDetail?.videoId)
        assertEquals(detail, updated.activeVideoDetail?.detail)
    }

    @Test
    fun `forNewSite clears cached data and overlays while keeping section and search preferences`() {
        val populated = CatalogUiState(
            activeSection = CatalogSection.BEST_RATED,
            starPrefix = "M",
            searchHistory = listOf("YAKO-104", "SSIS"),
            hasLoadedInitial = true
        ).pushSubListState(
            CatalogSubListState(target = CatalogListTarget.Genre("g1", "剧情"))
        )

        val reset = populated.forNewSite()
        assertEquals(CatalogSection.BEST_RATED, reset.activeSection)
        assertEquals("M", reset.starPrefix)
        assertEquals(listOf("YAKO-104", "SSIS"), reset.searchHistory)
        assertTrue(!reset.hasLoadedInitial)
        assertTrue(reset.overlayStack.isEmpty())
        assertTrue(reset.subListStack.isEmpty())
        assertTrue(reset.videoDetailStack.isEmpty())
    }

    @Test
    fun `replaceDirectDetail is ignored when user already pushed a VideoDetail on top`() {
        val state = CatalogUiState()
            .pushSubListState(CatalogSubListState(target = CatalogListTarget.Search(CatalogSearchType.BY_ID, "SSIS")))
            .pushVideoDetailState(VideoDetailState(videoId = "existing_vid"))

        val staleDetail = VideoDetail(
            videoId = "stale_vid",
            code = "SSIS-999",
            title = "Stale",
            coverUrl = "",
            releaseDate = "",
            lengthMinutes = "",
            director = null,
            maker = null,
            label = null,
            score = "",
            genres = emptyList(),
            cast = emptyList(),
            reviews = emptyList(),
            comments = emptyList()
        )
        val after = state.replaceDirectDetail(staleDetail)
        assertEquals(1, after.videoDetailStack.size)
        assertEquals("existing_vid", after.activeVideoDetail?.videoId)
        assertEquals(1, after.subListStack.size)
    }

    @Test
    fun `withSearchHistoryAdded deduplicates case-insensitively and caps size`() {
        var state = CatalogUiState()
        for (i in 1..12) {
            state = state.withSearchHistoryAdded("CODE-$i")
        }
        assertEquals(10, state.searchHistory.size)
        assertEquals("CODE-12", state.searchHistory.first())

        state = state.withSearchHistoryAdded("code-5")
        assertEquals(10, state.searchHistory.size)
        assertEquals("code-5", state.searchHistory.first())
    }
}
