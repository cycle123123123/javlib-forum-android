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
import com.javlib.forum.ui.screens.BlacklistScreen
import com.javlib.forum.ui.screens.CommentedListScreen
import com.javlib.forum.ui.screens.FavUsersScreen
import com.javlib.forum.ui.screens.SignatureScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.viewmodel.AccountSocialUiState
import com.javlib.forum.ui.viewmodel.AccountViewModel
import com.javlib.forum.ui.viewmodel.SocialSubPage

@Composable
fun SocialSubPageLayer(
    socialPage: SocialSubPage,
    accountState: AccountSocialUiState,
    accountViewModel: AccountViewModel,
    onOpenUserProfile: (String) -> Unit,
    onPmUser: (String) -> Unit,
    onOpenTopic: (topicId: Int, page: Int) -> Unit,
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
            when (socialPage) {
                SocialSubPage.FAV_USERS -> FavUsersScreen(
                    page = accountState.favUsersPage,
                    isLoading = accountState.isLoadingSocial,
                    error = accountState.socialError,
                    onBack = { accountViewModel.closeSocialPage() },
                    onRefresh = { accountViewModel.loadFavUsers() },
                    onOpenUserProfile = onOpenUserProfile,
                    onPmUser = onPmUser,
                    onRemoveUser = { user -> accountViewModel.removeFavUser(user) },
                    isMutating = accountState.isMutatingSocial
                )

                SocialSubPage.SIGNATURE -> SignatureScreen(
                    page = accountState.signaturePage,
                    isLoading = accountState.isLoadingSocial,
                    error = accountState.socialError,
                    onBack = { accountViewModel.closeSocialPage() },
                    onRefresh = { accountViewModel.loadSignature() },
                    onSave = { text -> accountViewModel.saveSignature(text) },
                    isMutating = accountState.isMutatingSocial
                )

                SocialSubPage.BLACKLIST -> BlacklistScreen(
                    page = accountState.blacklistPage,
                    isLoading = accountState.isLoadingSocial,
                    error = accountState.socialError,
                    onBack = { accountViewModel.closeSocialPage() },
                    onRefresh = { accountViewModel.loadBlacklist() },
                    onAddUser = { name -> accountViewModel.addBlacklistUser(name) },
                    onRemoveUser = { user -> accountViewModel.removeBlacklistUser(user) },
                    isMutating = accountState.isMutatingSocial
                )

                SocialSubPage.COMMENTED -> CommentedListScreen(
                    page = accountState.commentedListPage,
                    isLoading = accountState.isLoadingSocial,
                    error = accountState.socialError,
                    onBack = { accountViewModel.closeSocialPage() },
                    onRefresh = { accountViewModel.loadCommentedList(1) },
                    onLoadPage = { p -> accountViewModel.loadCommentedList(p) },
                    onOpenItem = { item ->
                        when (val target = ForumParser.parseForumLink(item.url)) {
                            is ForumLinkTarget.Topic -> {
                                accountViewModel.closeSocialPage()
                                onOpenTopic(target.topicId, target.page)
                            }
                            is ForumLinkTarget.Board -> {
                                accountViewModel.closeSocialPage()
                                onOpenBoard(target.boardId, target.page)
                            }
                            null -> if (item.url.isNotBlank()) {
                                onOpenWebView(item.title, item.url)
                            }
                        }
                    }
                )
            }
        }
    }
}
