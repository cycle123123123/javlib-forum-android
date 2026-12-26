package com.javlib.forum.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.javlib.forum.data.network.ForumLinkTarget
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.ui.screens.UserProfileScreen
import com.javlib.forum.ui.theme.IosColors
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
    onOpenWebView: (title: String, url: String) -> Unit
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
                            onOpenWebView("查看帖子/影片", url)
                        }
                    }
                }
            )
        }
    }
}
