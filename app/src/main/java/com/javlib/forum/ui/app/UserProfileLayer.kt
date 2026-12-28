package com.javlib.forum.ui.app

import androidx.compose.runtime.Composable
import com.javlib.forum.data.network.CatalogParser
import com.javlib.forum.data.network.ForumLinkTarget
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.ui.screens.UserProfileScreen
import com.javlib.forum.ui.viewmodel.UserProfileUiState
import com.javlib.forum.ui.viewmodel.UserProfileViewModel

@Composable
fun UserProfileLayer(
    userProfileState: UserProfileUiState,
    openDetailTopicId: Int?,
    userProfileViewModel: UserProfileViewModel,
    onPmUser: (String) -> Unit,
    onFilterTopicAuthor: (String) -> Unit,
    onOpenTopic: (topicId: Int, page: Int, pushToBackStack: Boolean) -> Unit,
    onOpenBoard: (boardId: Int, page: Int) -> Unit,
    mirrorHost: String,
    onOpenVideo: (videoId: String) -> Unit = {},
    onOpenWebView: (title: String, url: String) -> Unit
) {
    FullScreenLayer {
        val openedFromCurrentTopic = openDetailTopicId != null &&
            userProfileState.openedFromTopicId == openDetailTopicId
        UserProfileScreen(
            state = userProfileState,
            onBack = { userProfileViewModel.closeProfile() },
            onRefresh = { userProfileViewModel.refreshProfile() },
            onPmUser = onPmUser,
            onToggleFollow = { userProfileViewModel.toggleFollow() },
            onToggleBlock = { userProfileViewModel.toggleBlock() },
            onFilterTopicAuthor = if (openedFromCurrentTopic) {
                { author ->
                    onFilterTopicAuthor(author)
                    userProfileViewModel.closeProfile()
                }
            } else {
                null
            },
            onVisiblePosts = userProfileViewModel::onVisiblePosts,
            onLoadPostsPage = { page -> userProfileViewModel.loadUserPostsPage(page) },
            onOpenPostTarget = { url ->
                when (val target = ForumParser.parseForumLink(url)) {
                    is ForumLinkTarget.Topic -> {
                        userProfileViewModel.closeProfile()
                        onOpenTopic(target.topicId, target.page, openDetailTopicId != null)
                    }
                    is ForumLinkTarget.Board -> {
                        userProfileViewModel.closeProfile()
                        onOpenBoard(target.boardId, target.page)
                    }
                    null -> if (url.isNotBlank()) {
                        val videoId = CatalogParser.parseVideoLink(url, mirrorHost)
                        if (videoId != null) {
                            userProfileViewModel.closeProfile()
                            onOpenVideo(videoId)
                        } else {
                            onOpenWebView("查看帖子/影片", url)
                        }
                    }
                }
            }
        )
    }
}
