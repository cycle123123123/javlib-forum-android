package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.ForumTopic
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSearchBar
import com.javlib.forum.ui.viewmodel.FeedUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumFeedScreen(
    state: FeedUiState,
    mirrorHost: String,
    searchHistory: List<String>,
    onSelectBoard: (Int) -> Unit,
    onSearchChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onSearchClear: () -> Unit,
    onSelectSearchHistory: (String) -> Unit,
    onRemoveSearchHistory: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onOpenAuthorProfile: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenTopic: (ForumTopic) -> Unit,
    onLoadPage: (Int) -> Unit,
    onOpenCompose: () -> Unit,
    onOpenVerify: () -> Unit
) {
    val activeBoard = state.boards.find { it.id == state.activeBoardId } ?: state.boards.first()
    var searchMode by rememberSaveable { mutableIntStateOf(0) } // 0 = title, 1 = author
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val pageKey = "${state.activeBoardId}_${state.topicListPage?.currentPage ?: 1}"
    var lastPageKey by rememberSaveable { mutableStateOf(pageKey) }
    LaunchedEffect(pageKey) {
        if (lastPageKey != pageKey) {
            lastPageKey = pageKey
            listState.scrollToItem(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        // iOS Large Title Frosted Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(IosColors.GreenSoft)
                        .clickable { onOpenVerify() }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(IosColors.Green)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = mirrorHost.removePrefix("www."),
                        color = IosColors.Green,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = IosColors.Blue,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable { onRefresh() }
                    )
                    Row(
                        modifier = Modifier.clickable { onOpenCompose() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditNote,
                            contentDescription = "发帖",
                            tint = IosColors.Blue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = "发帖",
                            color = IosColors.Blue,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = "大众论坛",
                    color = IosColors.Label,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                if (activeBoard.topicsCount.isNotBlank()) {
                    Text(
                        text = "${activeBoard.topicsCount} 主题",
                        color = IosColors.Muted,
                        fontSize = 12.sp
                    )
                }
            }

            // Search row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IosSearchBar(
                    value = state.boardSearchQuery,
                    onValueChange = onSearchChange,
                    placeholder = if (searchMode == 0) "搜寻「${activeBoard.name}」主题标题" else "输入精确坛友用户名直达主页",
                    onSearch = {
                        if (searchMode == 1) {
                            val targetUser = state.boardSearchQuery.trim()
                            if (targetUser.isNotEmpty()) onOpenAuthorProfile(targetUser)
                        } else {
                            onSearchSubmit()
                        }
                    },
                    onClear = onSearchClear,
                    modifier = Modifier.weight(1f)
                )
                if (state.boardSearchQuery.isNotBlank()) {
                    Text(
                        text = if (searchMode == 0) "搜索" else "查找",
                        color = IosColors.Blue,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable {
                                if (searchMode == 1) {
                                    val targetUser = state.boardSearchQuery.trim()
                                    if (targetUser.isNotEmpty()) onOpenAuthorProfile(targetUser)
                                } else {
                                    onSearchSubmit()
                                }
                            }
                            .padding(horizontal = 4.dp)
                    )
                }
            }

            // Search Mode + History Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("搜标题" to 0, "查坛友" to 1).forEach { (label, modeIdx) ->
                    val active = searchMode == modeIdx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) IosColors.BlueSoft else IosColors.Fill)
                            .clickable { searchMode = modeIdx }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (active) IosColors.Blue else IosColors.SecondaryLabel,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
                if (searchMode == 0 && searchHistory.isNotEmpty()) {
                    searchHistory.forEach { kw ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(IosColors.Fill)
                                .clickable { onSelectSearchHistory(kw) }
                                .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = kw,
                                color = IosColors.Label,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "✕",
                                color = IosColors.Muted,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clickable { onRemoveSearchHistory(kw) }
                                    .padding(horizontal = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "清空",
                        color = IosColors.Muted,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable { onClearSearchHistory() }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            // Board Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.boards.forEach { board ->
                    val selected = board.id == state.activeBoardId
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) IosColors.Blue else IosColors.Fill)
                            .clickable { onSelectBoard(board.id) }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = board.name,
                            color = if (selected) Color.White else IosColors.SecondaryLabel,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
        IosHairline()

        // Content List with Pull-to-Refresh
        PullToRefreshBox(
            isRefreshing = state.isLoadingFeed,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.Top
            ) {
            if (state.isLoadingFeed && state.topicListPage == null) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
                    }
                }
            }

            if (state.feedError != null) {
                item {
                    Box(modifier = Modifier.padding(bottom = 12.dp)) {
                        IosGroupedCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = state.feedError,
                                color = IosColors.SecondaryLabel,
                                fontSize = 13.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onOpenVerify,
                                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("打开验证窗口", fontSize = 13.sp)
                                }
                                Button(
                                    onClick = onRefresh,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = IosColors.Fill,
                                        contentColor = IosColors.Label
                                    ),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("重试", fontSize = 13.sp)
                                }
                            }
                        }
                        }
                    }
                }
            }

            val page = state.topicListPage
            if (page != null && page.topics.isNotEmpty()) {
                val lastIdx = page.topics.lastIndex
                itemsIndexed(
                    items = page.topics,
                    key = { idx, topic -> "${topic.id}_$idx" }
                ) { idx, topic ->
                    val shape = when {
                        lastIdx == 0 -> RoundedCornerShape(14.dp)
                        idx == 0 -> RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
                        idx == lastIdx -> RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(IosColors.Surface)
                    ) {
                        TopicRowItem(topic = topic, onClick = { onOpenTopic(topic) })
                        if (idx < lastIdx) {
                            IosHairline(modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }

                // iOS Pagination Footer
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "‹ 上一页",
                            color = if (page.currentPage > 1) IosColors.Blue else IosColors.Muted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable(enabled = page.currentPage > 1) {
                                    onLoadPage(page.currentPage - 1)
                                }
                                .padding(8.dp)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(IosColors.BlueSoft)
                                .clickable {
                                    jumpInput = page.currentPage.toString()
                                    showJumpDialog = true
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "第 ${page.currentPage} / ${page.totalPages} 页 ▾",
                                color = IosColors.Blue,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Text(
                            text = "下一页 ›",
                            color = if (page.hasNextPage) IosColors.Blue else IosColors.Muted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable(enabled = page.hasNextPage) {
                                    onLoadPage(page.currentPage + 1)
                                }
                                .padding(8.dp)
                        )
                    }
                }
            } else if (!state.isLoadingFeed && state.feedError == null) {
                item {
                    IosGroupedCard {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "当前版块暂无帖子，可下拉或点击右上角刷新",
                                color = IosColors.Muted,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
        }
    }

    val currentPageObj = state.topicListPage
    if (showJumpDialog && currentPageObj != null) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            containerColor = IosColors.Surface,
            title = { Text("快速跳页", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请输入页码（1 ~ ${currentPageObj.totalPages}）",
                        color = IosColors.Muted,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = jumpInput,
                        onValueChange = { s -> jumpInput = s.filter { it.isDigit() } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                showJumpDialog = false
                                onLoadPage(1)
                            }
                        ) {
                            Text("首页", color = IosColors.Blue)
                        }
                        TextButton(
                            onClick = {
                                showJumpDialog = false
                                onLoadPage(currentPageObj.totalPages)
                            }
                        ) {
                            Text("直达末页 (${currentPageObj.totalPages})", color = IosColors.Blue)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = jumpInput.toIntOrNull()?.coerceIn(1, currentPageObj.totalPages) ?: currentPageObj.currentPage
                        showJumpDialog = false
                        onLoadPage(target)
                    }
                ) {
                    Text("跳转", color = IosColors.Blue, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }
}

@Composable
private fun TopicRowItem(
    topic: ForumTopic,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (topic.pinnedLevel == 2) {
                PinBadge(text = "总置顶", bg = IosColors.RedSoft, fg = IosColors.Red)
            } else if (topic.pinnedLevel == 1) {
                PinBadge(text = "置顶", bg = IosColors.OrangeSoft, fg = IosColors.Orange)
            }
            Text(
                text = topic.title,
                color = IosColors.Label,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = topic.author.ifBlank { "匿名" },
                    color = IosColors.SecondaryLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (topic.lastPostAt.isNotBlank()) {
                    val formattedTime = if (topic.lastPostAt.length >= 16) {
                        topic.lastPostAt.substring(5, 16)
                    } else {
                        topic.lastPostAt
                    }
                    Text(text = "·", color = IosColors.Muted, fontSize = 12.sp)
                    Text(
                        text = formattedTime,
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(IosColors.Fill)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${topic.postsCount.ifBlank { "0" }} 回复",
                    color = IosColors.SecondaryLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun PinBadge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .padding(top = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
