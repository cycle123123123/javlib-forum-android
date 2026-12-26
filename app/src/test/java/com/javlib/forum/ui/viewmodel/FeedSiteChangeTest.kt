package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.TopicListPage
import org.junit.Assert.*
import org.junit.Test

class FeedSiteChangeTest {
    @Test
    fun siteChangeDropsOldResultsWithoutLosingDraftOrNavigation() {
        val state = FeedUiState(
            activeTab = MainTab.ACCOUNT,
            activeBoardId = 12,
            topicListPage = TopicListPage(12, "old", emptyList(), 2, 3, true),
            boardSearchQuery = "old query",
            feedError = "old error",
            isLoadingFeed = true,
            composeBody = "draft"
        ).forNewSite()
        assertNull(state.topicListPage)
        assertNull(state.feedError)
        assertFalse(state.isLoadingFeed)
        assertEquals("", state.boardSearchQuery)
        assertEquals("draft", state.composeBody)
        assertEquals(12, state.activeBoardId)
        assertEquals(MainTab.ACCOUNT, state.activeTab)
    }
}
