package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.ForumPost
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.ui.screens.topic.FullScreenImageDialog
import com.javlib.forum.ui.screens.topic.PostFloorCard
import com.javlib.forum.ui.screens.topic.TopicReplySheet
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.viewmodel.TopicScrollTarget
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicDetailScreen(
    detail: TopicDetailPage,
    currentUsername: String,
    isLoading: Boolean,
    isSubmittingReply: Boolean,
    replyError: String?,
    error: String?,
    textOnlyMode: Boolean,
    isBookmarked: Boolean,
    opAuthor: String,
    expandedHiddenKeys: Set<String>,
    followedAuthors: Set<String>,
    blockedAuthors: Set<String>,
    authorFilter: String?,
    httpClient: OkHttpClient,
    pendingScrollTarget: TopicScrollTarget? = null,
    onScrollPositionChanged: (String, Int, Int) -> Unit = { _, _, _ -> },
    onScrollTargetConsumed: (Long) -> Unit = {},
    onAuthorFilterChange: (String?) -> Unit,
    onOpenUserProfile: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleBookmark: () -> Unit,
    onLoadPage: (Int) -> Unit,
    onToggleHidden: (String) -> Unit,
    onOpenWebView: () -> Unit,
    onOpenLink: (String) -> Unit,
    onPmUser: (String) -> Unit,
    onFollowUser: (String) -> Unit,
    onBlockUser: (String) -> Unit,
    onCopyFeedback: (String) -> Unit,
    onClearReplyError: () -> Unit,
    onSubmitReply: (String, () -> Unit) -> Unit,
    onEditPost: (String, String, () -> Unit) -> Unit,
    onOpenWebEdit: (String) -> Unit,
    onDeletePost: (String) -> Unit
) {
    var showReplySheet by remember(detail.topicId) { mutableStateOf(false) }
    var replyDraft by rememberSaveable(detail.topicId) { mutableStateOf("") }
    var replyTargetPost by remember(detail.topicId) { mutableStateOf<ForumPost?>(null) }
    var editingPost by remember(detail.topicId) { mutableStateOf<ForumPost?>(null) }
    var editDraft by remember(detail.topicId) { mutableStateOf("") }
    var confirmBlockAuthor by remember { mutableStateOf<String?>(null) }
    var confirmDeletePost by remember { mutableStateOf<ForumPost?>(null) }
    var previewImageUrl by remember { mutableStateOf<String?>(null) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }

    val listState = rememberLazyListState()
    val pageKey = "${detail.topicId}_${detail.currentPage}"
    var lastPageKey by rememberSaveable { mutableStateOf(pageKey) }

    LaunchedEffect(listState, pageKey) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (idx, offset) ->
            onScrollPositionChanged(pageKey, idx, offset)
        }
    }

    LaunchedEffect(pageKey, pendingScrollTarget?.token, detail.posts.size) {
        val target = pendingScrollTarget
        if (target != null && target.pageKey == pageKey) {
            if (detail.posts.isNotEmpty() || target.index == 0) {
                lastPageKey = pageKey
                listState.scrollToItem(
                    index = target.index.coerceAtLeast(0),
                    scrollOffset = target.offset.coerceAtLeast(0)
                )
                onScrollTargetConsumed(target.token)
            }
        } else if (lastPageKey != pageKey) {
            lastPageKey = pageKey
            listState.scrollToItem(0, 0)
        }
    }

    val effectiveOp = opAuthor.ifBlank { detail.opAuthor }
    val isOnlyOpActive = effectiveOp.isNotBlank() && authorFilter.equals(effectiveOp, ignoreCase = true)
    val visiblePosts = remember(detail.posts, authorFilter) {
        val target = authorFilter?.trim().orEmpty()
        if (target.isEmpty()) detail.posts
        else detail.posts.filter { it.author.equals(target, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        // iOS Inline Nav Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹ ${detail.boardName}",
                color = IosColors.Blue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onBack() }
            )
            Text(
                text = "主题 #${detail.topicId}",
                color = IosColors.Label,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (isBookmarked) "取消收藏" else "收藏",
                    tint = if (isBookmarked) IosColors.Orange else IosColors.Blue,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable { onToggleBookmark() }
                )
                Text(
                    text = "网页版",
                    color = IosColors.Blue,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { onOpenWebView() }
                )
            }
        }
        IosHairline()

        PullToRefreshBox(
            isRefreshing = isLoading,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    IosGroupedCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    text = detail.title,
                                    color = IosColors.Label,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 24.sp
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = when {
                                        isOnlyOpActive -> "仅看楼主 · 本页 ${visiblePosts.size} 楼"
                                        !authorFilter.isNullOrBlank() -> "仅看 $authorFilter · 本页 ${visiblePosts.size} 楼"
                                        else -> "${detail.boardName} · 本页 ${detail.posts.size} 楼"
                                    },
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!authorFilter.isNullOrBlank() && !isOnlyOpActive) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(IosColors.Blue)
                                                .clickable { onAuthorFilterChange(null) }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "仅看 $authorFilter ✕",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                    if (effectiveOp.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (isOnlyOpActive) IosColors.Blue else IosColors.Fill)
                                                .clickable {
                                                    onAuthorFilterChange(if (isOnlyOpActive) null else effectiveOp)
                                                }
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "只看楼主",
                                                color = if (isOnlyOpActive) Color.White else IosColors.SecondaryLabel,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(IosColors.BlueSoft)
                                            .clickable {
                                                jumpInput = detail.currentPage.toString()
                                                showJumpDialog = true
                                            }
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "第 ${detail.currentPage} / ${detail.totalPages} 页 ▾",
                                            color = IosColors.Blue,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (isLoading && detail.posts.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
                        }
                    }
                }

                if (error != null) {
                    item {
                        IosGroupedCard {
                            Text(
                                text = error,
                                color = IosColors.Red,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }

                items(visiblePosts, key = { it.id }) { post ->
                    val isOwnPost = currentUsername.isNotBlank() &&
                        post.author.equals(currentUsername, ignoreCase = true)
                    PostFloorCard(
                        post = post,
                        isOwnPost = isOwnPost,
                        textOnlyMode = textOnlyMode,
                        expandedHiddenKeys = expandedHiddenKeys,
                        isFollowed = post.author in followedAuthors,
                        isBlocked = post.author in blockedAuthors,
                        onToggleHidden = onToggleHidden,
                        onOpenImage = { url -> previewImageUrl = url },
                        onOpenLink = onOpenLink,
                        onCopyFeedback = onCopyFeedback,
                        onReplyToPost = {
                            editingPost = null
                            replyTargetPost = post
                            onClearReplyError()
                            showReplySheet = true
                        },
                        onQuote = {
                            editingPost = null
                            replyTargetPost = null
                            val excerpt = post.rawPlainText.take(300)
                            replyDraft = "[quote=${post.author} 于 ${post.timestamp} 说:]$excerpt[/quote]\n"
                            onClearReplyError()
                            showReplySheet = true
                        },
                        onPmUser = { onPmUser(post.author) },
                        onFollowUser = { onFollowUser(post.author) },
                        onRequestBlockUser = { confirmBlockAuthor = post.author },
                        onOpenUserProfile = { onOpenUserProfile(post.author) },
                        onEditPost = {
                            val originalBbcode = post.originalBbcode
                            if (originalBbcode == null) {
                                onOpenWebEdit(post.id)
                            } else {
                                replyTargetPost = null
                                editingPost = post
                                editDraft = originalBbcode
                                onClearReplyError()
                                showReplySheet = true
                            }
                        },
                        onRequestDeletePost = { confirmDeletePost = post }
                    )
                }

                if (detail.totalPages > 1) {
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
                                color = if (detail.currentPage > 1) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = detail.currentPage > 1) {
                                        onLoadPage(detail.currentPage - 1)
                                    }
                                    .padding(8.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(IosColors.BlueSoft)
                                    .clickable {
                                        jumpInput = detail.currentPage.toString()
                                        showJumpDialog = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "${detail.currentPage} / ${detail.totalPages} ▾",
                                    color = IosColors.Blue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Text(
                                text = "下一页 ›",
                                color = if (detail.hasNextPage) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = detail.hasNextPage) {
                                        onLoadPage(detail.currentPage + 1)
                                    }
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bottom iOS Quick Reply Bar
        IosHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(IosColors.Fill)
                    .clickable {
                        editingPost = null
                        replyTargetPost = null
                        onClearReplyError()
                        showReplySheet = true
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "写一条回复（支持 BBCode / 引用）...",
                    color = IosColors.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(IosColors.Blue)
                    .clickable {
                        editingPost = null
                        replyTargetPost = null
                        onClearReplyError()
                        showReplySheet = true
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "回复",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    val pendingBlock = confirmBlockAuthor
    if (pendingBlock != null) {
        AlertDialog(
            onDismissRequest = { confirmBlockAuthor = null },
            containerColor = IosColors.Surface,
            title = { Text("拉黑坛友", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Text(
                    text = "确定将「$pendingBlock」加入黑名单吗？加入后将同步到原站黑名单并折叠其发言。",
                    color = IosColors.SecondaryLabel,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmBlockAuthor = null
                        onBlockUser(pendingBlock)
                    }
                ) {
                    Text("确定拉黑", color = IosColors.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBlockAuthor = null }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }

    if (showJumpDialog) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            containerColor = IosColors.Surface,
            title = { Text("快速跳页", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请输入页码（1 ~ ${detail.totalPages}）",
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
                            Text("首页 (1)", color = IosColors.Blue)
                        }
                        TextButton(
                            onClick = {
                                showJumpDialog = false
                                onLoadPage(detail.totalPages)
                            }
                        ) {
                            Text("直达末页 (${detail.totalPages})", color = IosColors.Blue)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = jumpInput.toIntOrNull()?.coerceIn(1, detail.totalPages) ?: detail.currentPage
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

    val fullImg = previewImageUrl
    if (fullImg != null) {
        FullScreenImageDialog(
            imageUrl = fullImg,
            httpClient = httpClient,
            onDismiss = { previewImageUrl = null },
            onOpenInBrowser = onOpenLink,
            onSaveFeedback = onCopyFeedback
        )
    }

    val pendingDelete = confirmDeletePost
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDeletePost = null },
            containerColor = IosColors.Surface,
            title = { Text("删除楼层", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Text(
                    text = "确定要删除你在 #${pendingDelete.floor} 楼发表的内容吗？此操作不可撤销。",
                    color = IosColors.SecondaryLabel,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeletePost = null
                        onDeletePost(pendingDelete.id)
                    }
                ) {
                    Text("确定删除", color = IosColors.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeletePost = null }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }

    if (showReplySheet) {
        val currentEdit = editingPost
        val currentTarget = replyTargetPost

        TopicReplySheet(
            topicId = detail.topicId,
            draft = if (currentEdit == null) replyDraft else editDraft,
            editingPost = currentEdit,
            replyTargetPost = currentTarget,
            isSubmittingReply = isSubmittingReply,
            replyError = replyError,
            onDraftChange = { draft ->
                if (currentEdit == null) replyDraft = draft else editDraft = draft
            },
            onClearReplyTarget = { replyTargetPost = null },
            onClearReplyError = onClearReplyError,
            onDismiss = {
                showReplySheet = false
                editingPost = null
                editDraft = ""
                replyTargetPost = null
                onClearReplyError()
            },
            onSubmit = {
                if (currentEdit != null) {
                    if (editDraft.isBlank()) return@TopicReplySheet
                    onEditPost(currentEdit.id, editDraft) {
                        editDraft = ""
                        editingPost = null
                        showReplySheet = false
                    }
                } else {
                    val trimmed = replyDraft.trim()
                    if (trimmed.isEmpty()) return@TopicReplySheet
                    val finalBody = if (currentTarget != null) {
                        val excerpt = currentTarget.rawPlainText.take(120)
                        "[quote=${currentTarget.author} 于 ${currentTarget.timestamp} 说:]$excerpt[/quote]\n$trimmed"
                    } else {
                        trimmed
                    }
                    onSubmitReply(finalBody) {
                        replyDraft = ""
                        replyTargetPost = null
                        showReplySheet = false
                    }
                }
            }
        )
    }
}
