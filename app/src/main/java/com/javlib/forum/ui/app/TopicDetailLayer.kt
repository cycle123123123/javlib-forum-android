package com.javlib.forum.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.network.ForumLinkTarget
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.ui.screens.TopicDetailScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.viewmodel.TopicUiState
import com.javlib.forum.ui.viewmodel.TopicViewModel
import okhttp3.OkHttpClient

@Composable
fun TopicDetailLayer(
    openDetail: TopicDetailPage,
    topicState: TopicUiState,
    currentUsername: String,
    textOnlyMode: Boolean,
    isBookmarked: Boolean,
    followedAuthors: Set<String>,
    blockedAuthors: Set<String>,
    httpClient: OkHttpClient,
    topicViewModel: TopicViewModel,
    onOpenUserProfile: (author: String, fromTopicId: Int) -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenWebView: (title: String, relativeOrFullUrl: String) -> Unit,
    onOpenWebEdit: (postId: String) -> Unit,
    onOpenBoard: (boardId: Int, page: Int) -> Unit,
    onPmUser: (String) -> Unit,
    onCopyFeedback: (String) -> Unit,
    onTopicDeleted: (boardId: Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = IosColors.Background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            TopicDetailScreen(
                detail = openDetail,
                currentUsername = currentUsername,
                isLoading = topicState.isLoadingTopic,
                isSubmittingReply = topicState.isSubmittingReply,
                replyError = topicState.replyError,
                error = topicState.topicError,
                textOnlyMode = textOnlyMode,
                isBookmarked = isBookmarked,
                opAuthor = topicState.currentTopicOpAuthor,
                expandedHiddenKeys = topicState.expandedHiddenKeys,
                followedAuthors = followedAuthors,
                blockedAuthors = blockedAuthors,
                authorFilter = topicState.authorFilter,
                httpClient = httpClient,
                pendingScrollTarget = topicState.pendingScrollTarget,
                onScrollPositionChanged = { pk, idx, offset ->
                    topicViewModel.updateCurrentScrollPosition(pk, idx, offset)
                },
                onScrollTargetConsumed = { token ->
                    topicViewModel.consumeScrollTarget(token)
                },
                onAuthorFilterChange = { author -> topicViewModel.setAuthorFilter(author) },
                onOpenUserProfile = { author -> onOpenUserProfile(author, openDetail.topicId) },
                onBack = { topicViewModel.closeTopic() },
                onRefresh = { topicViewModel.refreshCurrentTopic() },
                onToggleBookmark = onToggleBookmark,
                onLoadPage = { page ->
                    topicViewModel.openTopic(openDetail.topicId, openDetail.boardId, page, openDetail.boardName)
                },
                onToggleHidden = { key -> topicViewModel.toggleHiddenBlock(key) },
                onOpenWebView = {
                    onOpenWebView(
                        "主题 #${openDetail.topicId}",
                        "publictopic.php?id=${openDetail.topicId}&page=${openDetail.currentPage}"
                    )
                },
                onOpenLink = { url ->
                    when (val target = ForumParser.parseForumLink(url)) {
                        is ForumLinkTarget.Topic -> {
                            topicViewModel.openTopic(
                                topicId = target.topicId,
                                boardId = openDetail.boardId,
                                page = target.page,
                                fallbackBoardName = "大众论坛",
                                pushToBackStack = target.topicId != openDetail.topicId
                            )
                        }
                        is ForumLinkTarget.Board -> {
                            topicViewModel.closeAllTopics()
                            onOpenBoard(target.boardId, target.page)
                        }
                        null -> {
                            onOpenWebView("查看链接", url)
                        }
                    }
                },
                onPmUser = onPmUser,
                onFollowUser = { author -> topicViewModel.followUserFromPost(author) },
                onBlockUser = { author -> topicViewModel.blockUserFromPost(author) },
                onCopyFeedback = onCopyFeedback,
                onClearReplyError = { topicViewModel.clearReplyError() },
                onSubmitReply = { draft, onDone ->
                    topicViewModel.submitReplyNative(
                        topicId = openDetail.topicId,
                        boardId = openDetail.boardId,
                        topicTitle = openDetail.replyTitle.ifBlank { "回覆: ${openDetail.title}" },
                        jsPostId = openDetail.jsPostId,
                        bbcodeBody = draft,
                        onSuccess = onDone
                    )
                },
                onEditPost = { postId, draft, onDone ->
                    topicViewModel.editPostNative(
                        topicId = openDetail.topicId,
                        boardId = openDetail.boardId,
                        topicTitle = openDetail.replyTitle.ifBlank { "回覆: ${openDetail.title}" },
                        postId = postId,
                        bbcodeBody = draft,
                        onSuccess = onDone
                    )
                },
                onOpenWebEdit = onOpenWebEdit,
                onDeletePost = { postId ->
                    topicViewModel.deletePostNative(
                        topicId = openDetail.topicId,
                        boardId = openDetail.boardId,
                        page = openDetail.currentPage,
                        postId = postId,
                        onTopicDeleted = onTopicDeleted
                    )
                }
            )
        }
    }
}
