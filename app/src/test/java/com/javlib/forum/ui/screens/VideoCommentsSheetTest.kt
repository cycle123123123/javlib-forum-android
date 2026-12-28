package com.javlib.forum.ui.screens

import com.javlib.forum.data.model.VideoComment
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoCommentsSheetTest {

    private val reviews = listOf(
        VideoComment(author = "r1", date = "2024-01-10", content = "review 1", score = "9"),
        VideoComment(author = "r2", date = "2025-02-01", content = "review 2", score = "8")
    )
    private val comments = listOf(
        VideoComment(author = "c1", date = "2024-05-01", content = "comment 1"),
        VideoComment(author = "c2", date = "", content = "comment without date")
    )

    @Test
    fun buildVisibleCommentEntries_filtersByTab() {
        val all = buildVisibleCommentEntries(reviews, comments, VideoCommentTab.ALL, VideoCommentSort.DEFAULT)
        assertEquals(listOf("r1", "r2", "c1", "c2"), all.map { it.comment.author })

        val onlyReviews = buildVisibleCommentEntries(reviews, comments, VideoCommentTab.REVIEWS, VideoCommentSort.DEFAULT)
        assertEquals(listOf("r1", "r2"), onlyReviews.map { it.comment.author })

        val onlyComments = buildVisibleCommentEntries(reviews, comments, VideoCommentTab.COMMENTS, VideoCommentSort.DEFAULT)
        assertEquals(listOf("c1", "c2"), onlyComments.map { it.comment.author })
    }

    @Test
    fun buildVisibleCommentEntries_sortsByLatestDateWithBlankDatesLast() {
        val sorted = buildVisibleCommentEntries(reviews, comments, VideoCommentTab.ALL, VideoCommentSort.LATEST)
        assertEquals(listOf("r2", "c1", "r1", "c2"), sorted.map { it.comment.author })
    }
}
