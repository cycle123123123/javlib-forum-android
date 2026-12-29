package com.javlib.forum.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.session.AppSessionState
import com.javlib.forum.data.session.AppStateStore
import com.javlib.forum.data.session.isAccountAuthMirrorUrl
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.ui.screens.AccountScreen
import com.javlib.forum.ui.screens.CatalogScreen
import com.javlib.forum.ui.screens.ForumFeedScreen
import com.javlib.forum.ui.screens.LibraryScreen
import com.javlib.forum.ui.screens.PmScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.viewmodel.CatalogUiState
import com.javlib.forum.ui.viewmodel.CatalogViewModel
import com.javlib.forum.ui.viewmodel.FeedUiState
import com.javlib.forum.ui.viewmodel.FeedViewModel
import com.javlib.forum.ui.viewmodel.MainTab
import com.javlib.forum.ui.viewmodel.PmUiState
import com.javlib.forum.ui.viewmodel.PmViewModel
import com.javlib.forum.ui.viewmodel.SocialSubPage

@Composable
fun MainTabContent(
    activeTab: MainTab,
    feedState: FeedUiState,
    catalogState: CatalogUiState,
    pmState: PmUiState,
    sessionState: AppSessionState,
    updateCoordinator: AppUpdateCoordinator,
    feedViewModel: FeedViewModel,
    catalogViewModel: CatalogViewModel,
    pmViewModel: PmViewModel,
    appStateStore: AppStateStore,
    onOpenAuthorProfile: (String) -> Unit,
    onOpenTopic: (topicId: Int, boardId: Int, page: Int, boardName: String) -> Unit,
    onOpenSocial: (SocialSubPage) -> Unit,
    onSwitchLanguage: (String) -> Unit
) {
    when (activeTab) {
        MainTab.FORUM -> ForumFeedScreen(
            state = feedState,
            mirrorHost = sessionState.mirrorHost,
            onSelectBoard = { feedViewModel.selectBoard(it) },
            onSearchChange = { feedViewModel.updateBoardSearch(it) },
            onSearchSubmit = { feedViewModel.submitBoardSearch() },
            onSearchClear = { feedViewModel.clearBoardSearch() },
            onOpenAuthorProfile = onOpenAuthorProfile,
            onRefresh = { feedViewModel.loadBoardTopics(feedState.activeBoardId, 1) },
            onOpenTopic = { topic ->
                val bName = feedState.boards.find { it.id == topic.boardId }?.name ?: "大众论坛"
                onOpenTopic(topic.id, topic.boardId, 1, bName)
            },
            onLoadPage = { page -> feedViewModel.loadBoardTopics(feedState.activeBoardId, page) },
            onOpenCompose = { feedViewModel.openComposeTopic() },
            onOpenVerify = { appStateStore.openCloudflareWebView() }
        )

        MainTab.CATALOG -> CatalogScreen(
            state = catalogState,
            textOnlyMode = sessionState.textOnlyMode,
            onSelectSection = { catalogViewModel.selectSection(it) },
            onSelectMode = { catalogViewModel.selectSectionMode(it) },
            onLoadPage = { catalogViewModel.loadSectionPage(it) },
            onRefresh = { catalogViewModel.refreshActiveSection() },
            onSelectStarPrefix = { catalogViewModel.selectStarPrefix(it) },
            onSearchTypeChange = { catalogViewModel.updateSearchType(it) },
            onSearchKeywordChange = { catalogViewModel.updateSearchKeyword(it) },
            onSearchSubmit = { catalogViewModel.submitSearch() },
            onSelectSearchHistory = { kw -> catalogViewModel.searchFromHistory(kw) },
            onClearSearchHistory = { catalogViewModel.clearSearchHistory() },
            onUpdateComboDraft = { transform -> catalogViewModel.updateComboDraft(transform) },
            onResetComboDraft = { catalogViewModel.resetComboDraft() },
            onLookupComboOptions = { kind, q -> catalogViewModel.lookupComboOptions(kind, q) },
            onClearComboLookup = { catalogViewModel.clearComboLookup() },
            onSubmitComboSearch = { onStarted -> catalogViewModel.submitComboSearch(onStarted) },
            onOpenSubList = { target -> catalogViewModel.openSubList(target) },
            onOpenVideo = { video ->
                catalogViewModel.openVideo(
                    videoId = video.videoId,
                    initialCode = video.code,
                    initialTitle = video.title
                )
            },
            onOpenVerify = { appStateStore.openCloudflareWebView() }
        )

        MainTab.SAVED -> LibraryScreen(
            bookmarks = sessionState.bookmarks,
            history = sessionState.history,
            videoBookmarks = sessionState.videoBookmarks,
            videoHistory = sessionState.videoHistory,
            textOnlyMode = sessionState.textOnlyMode,
            isCheckingBookmarks = sessionState.isCheckingBookmarks,
            bookmarkCheckProgress = sessionState.bookmarkCheckProgress,
            onCheckBookmarksUpdates = { appStateStore.checkBookmarksUpdates() },
            onOpenRecord = { rec ->
                val targetPage = if (rec.hasUpdate && rec.latestTotalPages > 0) {
                    rec.latestTotalPages
                } else {
                    rec.lastPage
                }
                onOpenTopic(rec.topicId, rec.boardId, targetPage, rec.boardName)
            },
            onRemoveBookmark = { tid -> appStateStore.removeBookmark(tid) },
            onClearHistory = { appStateStore.clearHistory() },
            onOpenVideo = { rec ->
                catalogViewModel.openVideo(
                    videoId = rec.videoId,
                    initialCode = rec.code,
                    initialTitle = rec.title
                )
            },
            onRemoveVideoBookmark = { vid -> appStateStore.removeVideoBookmark(vid) },
            onClearVideoHistory = { appStateStore.clearVideoHistory() }
        )

        MainTab.PM -> PmScreen(
            state = pmState,
            onSwitchBox = { outbox -> pmViewModel.loadPrivateMessages(outbox) },
            onOpenCompose = { pmViewModel.openPmCompose() },
            onCloseCompose = { pmViewModel.closePmCompose() },
            onRecipientChange = { pmViewModel.updatePmRecipientDraft(it) },
            onSubjectChange = { pmViewModel.updatePmSubjectDraft(it) },
            onBodyChange = { pmViewModel.updatePmBodyDraft(it) },
            onSendPm = { pmViewModel.sendPrivateMessage() },
            onOpenPmDetail = { pm -> pmViewModel.openPmDetail(pm) },
            onOpenLogin = { appStateStore.openLoginWebView() },
            onRetry = { pmViewModel.loadPrivateMessages(pmViewModel.uiState.value.pmOutbox) }
        )

        MainTab.ACCOUNT -> AccountScreen(
            state = sessionState,
            onOpenLogin = { appStateStore.openLoginWebView() },
            onOpenVerify = { appStateStore.openCloudflareWebView() },
            onRetryAccount = { appStateStore.loadAccountProfile() },
            onOpenSocial = onOpenSocial,
            onSwitchMirror = { host -> appStateStore.switchMirror(host) },
            onSwitchLanguage = onSwitchLanguage,
            onSelectThemeMode = { mode -> appStateStore.setThemeMode(mode) },
            onToggleTextOnly = { enabled -> appStateStore.toggleTextOnlyMode(enabled) },
            onExportBackupJson = { appStateStore.exportLocalBackupJson() },
            onImportBackupJson = { raw ->
                appStateStore.importLocalBackupJson(raw).also {
                    if (it.isSuccess) catalogViewModel.reloadSearchHistory()
                }
            },
            onShowMessage = { msg -> appStateStore.showSnack(msg) },
            onLogout = { appStateStore.logoutAccount() },
            updateCoordinator = updateCoordinator
        )
    }
}

private data class TabItem(
    val tab: MainTab,
    val label: String,
    val icon: ImageVector
)

@Composable
fun IosBottomTabBar(
    activeTab: MainTab,
    unreadPmCount: Int,
    onSelect: (MainTab) -> Unit
) {
    val tabs = listOf(
        TabItem(MainTab.FORUM, "论坛", Icons.Rounded.Forum),
        TabItem(MainTab.CATALOG, "影片", Icons.Rounded.Movie),
        TabItem(MainTab.SAVED, "收藏", Icons.Rounded.BookmarkBorder),
        TabItem(MainTab.PM, "私信", Icons.Rounded.MailOutline),
        TabItem(MainTab.ACCOUNT, "我的", Icons.Rounded.PersonOutline)
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(IosColors.Glass)
            .navigationBarsPadding()
    ) {
        IosHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { item ->
                val selected = item.tab == activeTab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(item.tab) }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) IosColors.Blue else IosColors.Muted,
                            modifier = Modifier.size(22.dp)
                        )
                        if (item.tab == MainTab.PM && unreadPmCount > 0) {
                            Box(
                                modifier = Modifier
                                    .offset(x = 8.dp, y = (-3).dp)
                                    .clip(CircleShape)
                                    .background(IosColors.Red)
                                    .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (unreadPmCount > 99) "99+" else unreadPmCount.toString(),
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Text(
                        text = item.label,
                        color = if (selected) IosColors.Blue else IosColors.Muted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
