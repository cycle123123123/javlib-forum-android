package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.VideoComment
import com.javlib.forum.data.network.CatalogParser
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline

internal enum class VideoCommentTab(val label: String) {
    ALL("全部"),
    REVIEWS("影评"),
    COMMENTS("评论")
}

internal enum class VideoCommentSort(val label: String) {
    DEFAULT("默认"),
    LATEST("最新")
}

internal data class VideoCommentEntry(
    val badge: String,
    val comment: VideoComment,
    val isReview: Boolean
)

internal fun buildVisibleCommentEntries(
    reviews: List<VideoComment>,
    comments: List<VideoComment>,
    tab: VideoCommentTab,
    sort: VideoCommentSort
): List<VideoCommentEntry> {
    val base = when (tab) {
        VideoCommentTab.ALL -> buildList(reviews.size + comments.size) {
            reviews.forEach { add(VideoCommentEntry("影评", it, isReview = true)) }
            comments.forEach { add(VideoCommentEntry("评论", it, isReview = false)) }
        }
        VideoCommentTab.REVIEWS -> reviews.map { VideoCommentEntry("影评", it, isReview = true) }
        VideoCommentTab.COMMENTS -> comments.map { VideoCommentEntry("评论", it, isReview = false) }
    }
    return when (sort) {
        VideoCommentSort.DEFAULT -> base
        VideoCommentSort.LATEST -> base.sortedWith(
            compareByDescending<VideoCommentEntry> { it.comment.date.isNotBlank() }
                .thenByDescending { it.comment.date }
        )
    }
}

@Composable
internal fun VideoCommentsBottomSheetContent(
    videoId: String,
    reviews: List<VideoComment>,
    comments: List<VideoComment>,
    selectedTab: VideoCommentTab,
    selectedSort: VideoCommentSort,
    mirrorHost: String,
    allLanguages: Boolean = false,
    hasMoreReviews: Boolean = false,
    hasMoreComments: Boolean = false,
    isLoadingMoreReviews: Boolean = false,
    isLoadingMoreComments: Boolean = false,
    onToggleAllLanguages: () -> Unit = {},
    onLoadMoreReviews: () -> Unit = {},
    onLoadMoreComments: () -> Unit = {},
    onSelectTab: (VideoCommentTab) -> Unit,
    onSelectSort: (VideoCommentSort) -> Unit,
    onHeaderClick: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onOpenWebView: (title: String, url: String) -> Unit
) {
    val totalCount = reviews.size + comments.size
    val entries = remember(reviews, comments, selectedTab, selectedSort) {
        buildVisibleCommentEntries(reviews, comments, selectedTab, selectedSort)
    }
    val sheetListState = rememberLazyListState()

    LaunchedEffect(videoId, selectedTab, selectedSort) {
        sheetListState.scrollToItem(0)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.95f)
            .background(IosColors.Surface)
    ) {
        // Drag handle + segmented tab bar (always visible in peek state)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onHeaderClick)
                .padding(horizontal = 14.dp)
                .padding(top = 10.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(IosColors.Muted.copy(alpha = 0.35f))
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.selectableGroup()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(IosColors.Fill)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                val tabs = listOf(
                    VideoCommentTab.ALL to totalCount,
                    VideoCommentTab.REVIEWS to reviews.size,
                    VideoCommentTab.COMMENTS to comments.size
                )
                tabs.forEach { (tab, count) ->
                    val selected = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) IosColors.Surface else IosColors.Fill.copy(alpha = 0f))
                            .then(
                                if (selected) {
                                    Modifier.border(
                                        width = 0.5.dp,
                                        color = IosColors.Hairline,
                                        shape = RoundedCornerShape(9.dp)
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .selectable(selected = selected, role = Role.Tab) { onSelectTab(tab) }
                            .padding(vertical = 9.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) IosColors.Label else IosColors.SecondaryLabel,
                                maxLines = 1
                            )
                            Text(
                                text = count.toString(),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) IosColors.SecondaryLabel else IosColors.Muted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        IosHairline()

        // Sub-header: summary count + sort toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when (selectedTab) {
                    VideoCommentTab.ALL -> "影评与评论 (${entries.size})"
                    VideoCommentTab.REVIEWS -> "影评 (${entries.size})"
                    VideoCommentTab.COMMENTS -> "短评 (${entries.size})"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = IosColors.SecondaryLabel
            )
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (allLanguages) IosColors.BlueSoft else IosColors.Fill)
                    .clickable(enabled = !isLoadingMoreComments && !isLoadingMoreReviews) {
                        onToggleAllLanguages()
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (allLanguages) "全部语言" else "当前语言",
                    fontSize = 11.sp,
                    fontWeight = if (allLanguages) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (allLanguages) IosColors.Blue else IosColors.SecondaryLabel
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(IosColors.Fill)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                VideoCommentSort.entries.forEach { sortOption ->
                    val selected = sortOption == selectedSort
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) IosColors.Surface else IosColors.Fill.copy(alpha = 0f))
                            .clickable { onSelectSort(sortOption) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sortOption.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) IosColors.Label else IosColors.SecondaryLabel
                        )
                    }
                }
            }
        }

        IosHairline()

        if (entries.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = when {
                        isLoadingMoreComments || isLoadingMoreReviews -> "加载中…"
                        selectedTab == VideoCommentTab.ALL -> "暂无影评与评论"
                        selectedTab == VideoCommentTab.REVIEWS -> "暂无影评"
                        else -> "暂无评论"
                    },
                    color = IosColors.Muted,
                    fontSize = 14.sp
                )
                if (!allLanguages && !isLoadingMoreComments && !isLoadingMoreReviews) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "切换全部语言查看 ›",
                        color = IosColors.Blue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleAllLanguages)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        } else {
            LazyColumn(
                state = sheetListState,
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                itemsIndexed(
                    items = entries,
                    key = { idx, item ->
                        "${item.badge}_${item.comment.author}_${item.comment.date}_$idx"
                    }
                ) { idx, entry ->
                    if (idx > 0) {
                        IosHairline(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    VideoCommentSheetRow(
                        entry = entry,
                        showBadge = selectedTab == VideoCommentTab.ALL,
                        mirrorHost = mirrorHost,
                        onOpenVideo = onOpenVideo,
                        onOpenWebView = onOpenWebView
                    )
                }
                val showLoadMoreReviews = (selectedTab == VideoCommentTab.ALL || selectedTab == VideoCommentTab.REVIEWS) &&
                    (hasMoreReviews || isLoadingMoreReviews)
                val showLoadMoreComments = (selectedTab == VideoCommentTab.ALL || selectedTab == VideoCommentTab.COMMENTS) &&
                    (hasMoreComments || isLoadingMoreComments)
                if (showLoadMoreReviews || showLoadMoreComments) {
                    item(key = "load_more_footer") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (showLoadMoreReviews) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(IosColors.OrangeSoft)
                                        .clickable(enabled = !isLoadingMoreReviews, onClick = onLoadMoreReviews)
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isLoadingMoreReviews) "加载影评中…" else "加载更多影评",
                                        color = IosColors.Orange,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (showLoadMoreComments) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(IosColors.BlueSoft)
                                        .clickable(enabled = !isLoadingMoreComments, onClick = onLoadMoreComments)
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isLoadingMoreComments) "加载评论中…" else "加载更多评论",
                                        color = IosColors.Blue,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoCommentSheetRow(
    entry: VideoCommentEntry,
    showBadge: Boolean,
    mirrorHost: String,
    onOpenVideo: (String) -> Unit,
    onOpenWebView: (title: String, url: String) -> Unit
) {
    val comment = entry.comment
    var isExpanded by remember(comment.author, comment.date, comment.content) {
        mutableStateOf(false)
    }
    var canExpand by remember(comment.author, comment.date, comment.content) {
        mutableStateOf(false)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = comment.author.ifBlank { "匿名用户" },
                color = IosColors.Blue,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (showBadge) {
                Text(
                    text = entry.badge,
                    color = if (entry.isReview) IosColors.Orange else IosColors.Blue,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (entry.isReview) IosColors.Orange.copy(alpha = 0.12f)
                            else IosColors.Blue.copy(alpha = 0.1f)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (comment.score.isNotBlank()) {
                Text(
                    text = "★ ${comment.score}",
                    color = IosColors.Orange,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (comment.content.isNotBlank()) {
            val linkStyle = TextLinkStyles(
                style = SpanStyle(
                    color = IosColors.Blue,
                    textDecoration = TextDecoration.Underline
                )
            )
            val annotatedContent = remember(comment.content, mirrorHost) {
                val matches = findHttpUrls(comment.content)
                buildAnnotatedString {
                    append(comment.content)
                    matches.forEach { (range, url) ->
                        addLink(
                            LinkAnnotation.Clickable(
                                tag = "URL",
                                styles = linkStyle,
                                linkInteractionListener = {
                                    val targetVideoId = CatalogParser.parseVideoLink(url, mirrorHost)
                                    if (targetVideoId != null) {
                                        onOpenVideo(targetVideoId)
                                    } else {
                                        onOpenWebView("查看链接", url)
                                    }
                                }
                            ),
                            start = range.first,
                            end = range.last + 1
                        )
                    }
                }
            }
            Text(
                text = annotatedContent,
                color = IosColors.Label,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                maxLines = if (isExpanded) Int.MAX_VALUE else 5,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (!isExpanded && result.hasVisualOverflow) {
                        canExpand = true
                    }
                }
            )
        }

        if (canExpand || comment.date.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canExpand) {
                    Text(
                        text = if (isExpanded) "收起" else "展开",
                        color = IosColors.Blue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { isExpanded = !isExpanded }
                            .padding(vertical = 2.dp, horizontal = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (comment.date.isNotBlank()) {
                    Text(
                        text = comment.date,
                        color = IosColors.Muted,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
