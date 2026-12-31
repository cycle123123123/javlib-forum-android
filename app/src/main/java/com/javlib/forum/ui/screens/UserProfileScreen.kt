package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.viewmodel.UserProfileUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserProfileScreen(
    state: UserProfileUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onPmUser: (String) -> Unit,
    onToggleFollow: () -> Unit,
    onToggleBlock: () -> Unit,
    onFilterTopicAuthor: ((String) -> Unit)? = null,
    onLoadPostsPage: (Int) -> Unit,
    onVisiblePosts: (Long, List<Int>) -> Unit,
    onOpenPostTarget: (String) -> Unit
) {
    val displayName = state.profile?.username ?: state.activeUsername.orEmpty()
    val postsPage = state.postsPage
    val listState = rememberLazyListState()
    val version = state.postsVersion
    val postKeyPrefix = "post:$version:"
    LaunchedEffect(listState, version) {
        if (version == 0L) return@LaunchedEffect
        try {
            snapshotFlow {
                if (listState.isScrollInProgress) emptyList() else {
                    listState.layoutInfo.visibleItemsInfo.mapNotNull { row ->
                        val key = row.key as? String ?: return@mapNotNull null
                        if (key.startsWith(postKeyPrefix)) key.substringAfterLast(':').toIntOrNull() else null
                    }
                }
            }.collect { onVisiblePosts(version, it) }
        } finally {
            onVisiblePosts(version, emptyList())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹ 返回",
                color = IosColors.Blue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onBack() }
            )
            Text(
                text = displayName.ifBlank { "坛友主页" },
                color = IosColors.Label,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "刷新",
                color = IosColors.Blue,
                fontSize = 15.sp,
                modifier = Modifier.clickable { onRefresh() }
            )
        }
        IosHairline()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                IosGroupedCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(IosColors.Blue, IosColors.Indigo)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = displayName.take(2).uppercase().ifBlank { "?" },
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = displayName,
                                    color = IosColors.Label,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                val locationText = state.profile?.location?.ifBlank { null }
                                    ?: if (state.isLoadingProfile) "正在读取资料..." else "未公开地区信息"
                                Text(
                                    text = locationText,
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        if (!state.profileError.isNullOrBlank()) {
                            Text(
                                text = state.profileError,
                                color = IosColors.Red,
                                fontSize = 12.sp
                            )
                        }

                        val profile = state.profile
                        if (profile != null) {
                            if (profile.bio.isNotBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("个人简介", color = IosColors.Muted, fontSize = 11.sp)
                                    Text(
                                        text = profile.bio,
                                        color = IosColors.Label,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                }
                            }
                            if (profile.signature.isNotBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("签名档", color = IosColors.Muted, fontSize = 11.sp)
                                    Text(
                                        text = profile.signature,
                                        color = IosColors.SecondaryLabel,
                                        fontSize = 12.sp,
                                        fontStyle = FontStyle.Italic
                                    )
                                }
                            }
                            val badges = buildList {
                                if (profile.postsCountLabel.isNotBlank()) add(profile.postsCountLabel)
                                addAll(profile.statsBadges)
                            }
                            if (badges.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    badges.forEach { badge ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(IosColors.Fill)
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            Text(badge, color = IosColors.SecondaryLabel, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }

                        IosHairline()

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionPill(
                                text = "发私信",
                                bg = IosColors.BlueSoft,
                                fg = IosColors.Blue,
                                enabled = displayName.isNotBlank(),
                                onClick = { onPmUser(displayName) }
                            )
                            val followed = profile?.isFollowed == true
                            ActionPill(
                                text = if (followed) "已关注（点击取消）" else "关注坛友",
                                bg = if (followed) IosColors.GreenSoft else IosColors.Fill,
                                fg = if (followed) IosColors.Green else IosColors.Label,
                                enabled = state.profile != null && !state.isMutatingRelation && !state.isLoadingProfile,
                                onClick = onToggleFollow
                            )
                            val blocked = profile?.isBlocked == true
                            ActionPill(
                                text = if (blocked) "已拉黑（点击移出）" else "拉黑",
                                bg = if (blocked) IosColors.RedSoft else IosColors.Fill,
                                fg = if (blocked) IosColors.Red else IosColors.SecondaryLabel,
                                enabled = state.profile != null && !state.isMutatingRelation && !state.isLoadingProfile,
                                onClick = onToggleBlock
                            )
                            if (onFilterTopicAuthor != null && displayName.isNotBlank()) {
                                ActionPill(
                                    text = "只看 TA 在本帖发言",
                                    bg = IosColors.Blue,
                                    fg = Color.White,
                                    enabled = true,
                                    onClick = { onFilterTopicAuthor(displayName) }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "发表的文章与评论",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (postsPage != null && postsPage.totalPages > 1) {
                        Text(
                            text = "第 ${postsPage.currentPage} / ${postsPage.totalPages} 页",
                            color = IosColors.Muted,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (state.isLoadingPosts && (postsPage == null || postsPage.items.isEmpty())) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
                    }
                }
            } else if (!state.postsError.isNullOrBlank() && (postsPage == null || postsPage.items.isEmpty())) {
                item {
                    IosGroupedCard {
                        Text(
                            text = state.postsError,
                            color = IosColors.Red,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else if (postsPage == null || postsPage.items.isEmpty()) {
                item {
                    IosGroupedCard {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无公开发表的文章或评论", color = IosColors.Muted, fontSize = 14.sp)
                        }
                    }
                }
            } else {
                itemsIndexed(postsPage.items, key = { idx, _ -> "$postKeyPrefix$idx" }) { _, item ->
                    IosGroupedCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = item.targetUrl.isNotBlank()) {
                                    onOpenPostTarget(item.targetUrl)
                                }
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (item.targetTitle.isNotBlank()) {
                                Text(
                                    text = item.targetTitle,
                                    color = IosColors.Label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 19.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = item.excerpt,
                                color = IosColors.SecondaryLabel,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (item.flagCode.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(IosColors.Fill)
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        ) {
                                            Text(item.flagCode, color = IosColors.Muted, fontSize = 10.sp)
                                        }
                                    }
                                    if (item.timestamp.isNotBlank()) {
                                        Text(
                                            text = item.timestamp,
                                            color = IosColors.Muted,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                if (item.targetUrl.isNotBlank()) {
                                    Text(
                                        text = "查看原帖 ›",
                                        color = IosColors.Blue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                if (postsPage.totalPages > 1) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "‹ 上一页",
                                color = if (postsPage.currentPage > 1) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = postsPage.currentPage > 1) {
                                        onLoadPostsPage(postsPage.currentPage - 1)
                                    }
                                    .padding(8.dp)
                            )
                            Text(
                                text = "${postsPage.currentPage} / ${postsPage.totalPages}",
                                color = IosColors.Muted,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "下一页 ›",
                                color = if (postsPage.hasNextPage) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = postsPage.hasNextPage) {
                                        onLoadPostsPage(postsPage.currentPage + 1)
                                    }
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPill(
    text: String,
    bg: Color,
    fg: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
