package com.javlib.forum

import android.os.Bundle
import android.webkit.WebView
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javlib.forum.data.network.ForumLinkTarget
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.data.session.AppStateStore
import com.javlib.forum.data.session.isAccountAuthMirrorUrl
import com.javlib.forum.ui.screens.AccountScreen
import com.javlib.forum.ui.screens.BlacklistScreen
import com.javlib.forum.ui.screens.CommentedListScreen
import com.javlib.forum.ui.screens.ComposeTopicScreen
import com.javlib.forum.ui.screens.FavUsersScreen
import com.javlib.forum.ui.screens.ForumFeedScreen
import com.javlib.forum.ui.screens.LibraryScreen
import com.javlib.forum.ui.screens.PmComposeModalScreen
import com.javlib.forum.ui.screens.PmDetailScreen
import com.javlib.forum.ui.screens.PmScreen
import com.javlib.forum.ui.screens.SignatureScreen
import com.javlib.forum.ui.screens.TopicDetailScreen
import com.javlib.forum.ui.screens.UserProfileScreen
import com.javlib.forum.ui.screens.WebViewModalScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosLightTheme
import com.javlib.forum.ui.viewmodel.AccountViewModel
import com.javlib.forum.ui.viewmodel.FeedViewModel
import com.javlib.forum.ui.viewmodel.MainTab
import com.javlib.forum.ui.viewmodel.PmViewModel
import com.javlib.forum.ui.viewmodel.SocialSubPage
import com.javlib.forum.ui.viewmodel.TopicViewModel
import com.javlib.forum.ui.viewmodel.UserProfileViewModel

class MainActivity : ComponentActivity() {
    private val feedViewModel: FeedViewModel by viewModels()
    private val topicViewModel: TopicViewModel by viewModels()
    private val pmViewModel: PmViewModel by viewModels()
    private val accountViewModel: AccountViewModel by viewModels()
    private val userProfileViewModel: UserProfileViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as JavLibApplication
        val appStateStore = app.appStateStore

        setContent {
            val darkMode by appStateStore.darkModeFlow.collectAsStateWithLifecycle(initialValue = app.sessionStore.darkMode)
            val view = LocalView.current
            IosLightTheme(darkTheme = darkMode) {
                val bgArgb = IosColors.Background.toArgb()
                val glassArgb = IosColors.Glass.toArgb()
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !darkMode
                    controller.isAppearanceLightNavigationBars = !darkMode
                    window.statusBarColor = bgArgb
                    window.navigationBarColor = glassArgb
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    // Attach the singleton Chromium fetch WebView to the real Activity Window (1dp invisible)
                    AndroidView(
                        modifier = Modifier
                            .size(1.dp)
                            .alpha(0f),
                        factory = { ctx ->
                            app.repository.webEngine.configureWebView(WebView(ctx))
                        },
                        onRelease = { wv ->
                            app.repository.webEngine.detachAndDestroy(wv)
                        }
                    )
                    JavLibForumApp(
                        appStateStore = appStateStore,
                        feedViewModel = feedViewModel,
                        topicViewModel = topicViewModel,
                        pmViewModel = pmViewModel,
                        accountViewModel = accountViewModel,
                        userProfileViewModel = userProfileViewModel
                    )
                }
            }
        }
    }
}

@Composable
private fun JavLibForumApp(
    appStateStore: AppStateStore,
    feedViewModel: FeedViewModel,
    topicViewModel: TopicViewModel,
    pmViewModel: PmViewModel,
    accountViewModel: AccountViewModel,
    userProfileViewModel: UserProfileViewModel
) {
    val sessionState by appStateStore.state.collectAsStateWithLifecycle()
    val feedState by feedViewModel.uiState.collectAsStateWithLifecycle()
    val topicState by topicViewModel.uiState.collectAsStateWithLifecycle()
    val pmState by pmViewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountViewModel.uiState.collectAsStateWithLifecycle()
    val userProfileState by userProfileViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val saveableStateHolder = rememberSaveableStateHolder()
    val appContext = LocalContext.current.applicationContext

    LaunchedEffect(Unit) {
        if (appStateStore.state.value.autoCheckUpdate) {
            appStateStore.checkForUpdates(manual = false, context = appContext)
        }
    }

    LaunchedEffect(Unit) {
        appStateStore.refreshEvents.collect { event ->
            if (event.refreshFeedOrTopic) {
                if (topicViewModel.uiState.value.openTopicDetail != null) {
                    topicViewModel.refreshCurrentTopic()
                } else {
                    feedViewModel.bootstrapBoardsAndFeed()
                }
            }
            if (event.refreshPm) {
                pmViewModel.cancelPendingRequestsForSessionChange()
                if (feedViewModel.uiState.value.activeTab == MainTab.PM) {
                    pmViewModel.loadPrivateMessages(pmViewModel.uiState.value.pmOutbox)
                }
            }
            if (event.refreshFeedOrTopic || event.refreshAccount || event.refreshPm) {
                accountViewModel.onSessionChanged(reloadActivePage = true)
            }
        }
    }

    LaunchedEffect(sessionState.snackMessage) {
        val msg = sessionState.snackMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            appStateStore.clearSnack()
        }
    }

    val webTask = sessionState.webViewTask
    val pmTarget = pmState.pmModalRecipient
    val pmDetail = pmState.openPmDetail
    val activeUserProfile = userProfileState.activeUsername
    val socialPage = accountState.activeSocialPage
    val openDetail = topicState.openTopicDetail

    // Back gesture handling in reverse Z-stack order
    BackHandler(
        enabled = webTask != null ||
            pmTarget != null ||
            pmDetail != null ||
            feedState.showComposeTopic ||
            activeUserProfile != null ||
            openDetail != null ||
            socialPage != null
    ) {
        when {
            webTask != null -> appStateStore.closeWebViewTask()
            pmTarget != null -> pmViewModel.closePmModal()
            pmDetail != null -> pmViewModel.closePmDetail()
            feedState.showComposeTopic -> feedViewModel.closeComposeTopic()
            activeUserProfile != null -> userProfileViewModel.closeProfile()
            openDetail != null -> topicViewModel.closeTopic()
            socialPage != null -> accountViewModel.closeSocialPage()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Layer 1 (Base, always mounted): Main 4-Tab iOS Scaffold
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(IosColors.Background)
                .statusBarsPadding(),
            containerColor = IosColors.Background,
            bottomBar = {
                IosBottomTabBar(
                    activeTab = feedState.activeTab,
                    unreadPmCount = sessionState.unreadPmCount,
                    onSelect = { tab ->
                        userProfileViewModel.closeProfile()
                        topicViewModel.closeAllTopics()
                        accountViewModel.closeSocialPage()
                        feedViewModel.selectTab(tab)
                        when (tab) {
                            MainTab.PM -> pmViewModel.loadPrivateMessages(pmViewModel.uiState.value.pmOutbox)
                            MainTab.ACCOUNT -> appStateStore.loadAccountProfile()
                            else -> Unit
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                saveableStateHolder.SaveableStateProvider(feedState.activeTab) {
                    when (feedState.activeTab) {
                        MainTab.FORUM -> ForumFeedScreen(
                            state = feedState,
                            mirrorHost = sessionState.mirrorHost,
                            searchHistory = sessionState.searchHistory,
                            onSelectBoard = { feedViewModel.selectBoard(it) },
                            onSearchChange = { feedViewModel.updateBoardSearch(it) },
                            onSearchSubmit = { feedViewModel.submitBoardSearch() },
                            onSearchClear = { feedViewModel.clearBoardSearch() },
                            onSelectSearchHistory = { kw ->
                                feedViewModel.updateBoardSearch(kw)
                                feedViewModel.submitBoardSearch()
                            },
                            onRemoveSearchHistory = { kw -> feedViewModel.removeSearchHistoryItem(kw) },
                            onClearSearchHistory = { feedViewModel.clearSearchHistory() },
                            onOpenAuthorProfile = { username -> userProfileViewModel.openUserProfile(username) },
                            onRefresh = { feedViewModel.loadBoardTopics(feedState.activeBoardId, 1) },
                            onOpenTopic = { topic ->
                                val bName = feedState.boards.find { it.id == topic.boardId }?.name ?: "大众论坛"
                                topicViewModel.openTopic(topic.id, topic.boardId, 1, bName)
                            },
                            onLoadPage = { page -> feedViewModel.loadBoardTopics(feedState.activeBoardId, page) },
                            onOpenCompose = { feedViewModel.openComposeTopic() },
                            onOpenVerify = { appStateStore.openCloudflareWebView() }
                        )

                        MainTab.SAVED -> LibraryScreen(
                            bookmarks = sessionState.bookmarks,
                            history = sessionState.history,
                            isCheckingBookmarks = sessionState.isCheckingBookmarks,
                            bookmarkCheckProgress = sessionState.bookmarkCheckProgress,
                            onCheckBookmarksUpdates = { appStateStore.checkBookmarksUpdates() },
                            onOpenRecord = { rec ->
                                val targetPage = if (rec.hasUpdate && rec.latestTotalPages > 0) {
                                    rec.latestTotalPages
                                } else {
                                    rec.lastPage
                                }
                                topicViewModel.openTopic(rec.topicId, rec.boardId, targetPage, rec.boardName)
                            },
                            onRemoveBookmark = { tid -> appStateStore.removeBookmark(tid) },
                            onClearHistory = { appStateStore.clearHistory() }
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
                            onOpenSocial = { sub -> accountViewModel.openSocialPage(sub) },
                            onSwitchMirror = { host -> appStateStore.switchMirror(host) },
                            onSwitchLanguage = { lang ->
                                feedViewModel.clearSearchDraft()
                                appStateStore.switchLanguage(lang)
                            },
                            onToggleDarkMode = { enabled -> appStateStore.toggleDarkMode(enabled) },
                            onToggleTextOnly = { enabled -> appStateStore.toggleTextOnlyMode(enabled) },
                            onOpenWebPage = { title, url ->
                                appStateStore.openInAppWebView(
                                    title = title,
                                    relativeOrFullUrl = url,
                                    refreshOnClose = isAccountAuthMirrorUrl(
                                        appStateStore.sessionStore.buildUrl(url),
                                        appStateStore.sessionStore.mirrorHost
                                    )
                                )
                            },
                            onCheckUpdate = { appStateStore.checkForUpdates(manual = true, context = appContext) },
                            onToggleAutoCheckUpdate = { enabled -> appStateStore.toggleAutoCheckUpdate(enabled) },
                            onToggleRootSilentInstall = { enabled -> appStateStore.toggleRootSilentInstall(enabled) },
                            onToggleAutoSilentUpdate = { enabled -> appStateStore.toggleAutoSilentUpdate(enabled) },
                            onUpdateGithubRepo = { repo -> appStateStore.updateGithubRepo(repo) }
                        )
                    }
                }
            }
        }

        // Layer 2: Social SubPages
        if (socialPage != null) {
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
                            onOpenUserProfile = { username -> userProfileViewModel.openUserProfile(username) },
                            onPmUser = { username -> pmViewModel.openPmModal(username) },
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
                                        topicViewModel.openTopic(topicId = target.topicId, page = target.page)
                                    }
                                    is ForumLinkTarget.Board -> {
                                        accountViewModel.closeSocialPage()
                                        topicViewModel.closeAllTopics()
                                        feedViewModel.selectBoard(target.boardId, switchToForumTab = true, page = target.page)
                                    }
                                    null -> if (item.url.isNotBlank()) {
                                        appStateStore.openInAppWebView(item.title, item.url)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        // Layer 3: Topic Detail
        if (openDetail != null) {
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
                        currentUsername = if (sessionState.userProfile.loggedIn) sessionState.userProfile.username else "",
                        isLoading = topicState.isLoadingTopic,
                        isSubmittingReply = topicState.isSubmittingReply,
                        replyError = topicState.replyError,
                        error = topicState.topicError,
                        textOnlyMode = sessionState.textOnlyMode,
                        isBookmarked = sessionState.bookmarks.any { it.topicId == openDetail.topicId },
                        opAuthor = topicState.currentTopicOpAuthor,
                        expandedHiddenKeys = topicState.expandedHiddenKeys,
                        followedAuthors = sessionState.followedAuthors,
                        blockedAuthors = sessionState.blockedAuthors,
                        authorFilter = topicState.authorFilter,
                        httpClient = appStateStore.repository.httpClient,
                        pendingScrollTarget = topicState.pendingScrollTarget,
                        onScrollPositionChanged = { pk, idx, offset ->
                            topicViewModel.updateCurrentScrollPosition(pk, idx, offset)
                        },
                        onScrollTargetConsumed = { token ->
                            topicViewModel.consumeScrollTarget(token)
                        },
                        onAuthorFilterChange = { author -> topicViewModel.setAuthorFilter(author) },
                        onOpenUserProfile = { author ->
                            userProfileViewModel.openUserProfile(author, fromTopicId = openDetail.topicId)
                        },
                        onBack = { topicViewModel.closeTopic() },
                        onRefresh = { topicViewModel.refreshCurrentTopic() },
                        onToggleBookmark = { appStateStore.toggleBookmark(openDetail) },
                        onLoadPage = { page ->
                            topicViewModel.openTopic(openDetail.topicId, openDetail.boardId, page, openDetail.boardName)
                        },
                        onToggleHidden = { key -> topicViewModel.toggleHiddenBlock(key) },
                        onOpenWebView = {
                            appStateStore.openInAppWebView(
                                title = "主题 #${openDetail.topicId}",
                                relativeOrFullUrl = "publictopic.php?id=${openDetail.topicId}&page=${openDetail.currentPage}"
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
                                    feedViewModel.selectBoard(
                                        boardId = target.boardId,
                                        switchToForumTab = true,
                                        page = target.page
                                    )
                                }
                                null -> {
                                    appStateStore.openInAppWebView(
                                        title = "查看链接",
                                        relativeOrFullUrl = url
                                    )
                                }
                            }
                        },
                        onPmUser = { author -> pmViewModel.openPmModal(author) },
                        onFollowUser = { author -> topicViewModel.followUserFromPost(author) },
                        onBlockUser = { author -> topicViewModel.blockUserFromPost(author) },
                        onCopyFeedback = { msg -> appStateStore.showSnack(msg) },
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
                        onOpenWebEdit = { postId ->
                            appStateStore.openInAppWebView(
                                title = "在网页中编辑楼层",
                                relativeOrFullUrl = "publictopic.php?id=${openDetail.topicId}&page=${openDetail.currentPage}#post_$postId",
                                refreshOnClose = true
                            )
                        },
                        onDeletePost = { postId ->
                            topicViewModel.deletePostNative(
                                topicId = openDetail.topicId,
                                boardId = openDetail.boardId,
                                page = openDetail.currentPage,
                                postId = postId,
                                onTopicDeleted = { bid -> feedViewModel.loadBoardTopics(bid, 1) }
                            )
                        }
                    )
                }
            }
        }

        // Layer 3.5: Native User Profile (from Topic, Search, or FavUsers)
        if (activeUserProfile != null) {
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
                    val openedFromCurrentTopic = openDetail != null &&
                        userProfileState.openedFromTopicId == openDetail.topicId
                    UserProfileScreen(
                        state = userProfileState,
                        onBack = { userProfileViewModel.closeProfile() },
                        onRefresh = { userProfileViewModel.refreshProfile() },
                        onPmUser = { username -> pmViewModel.openPmModal(username) },
                        onToggleFollow = { userProfileViewModel.toggleFollow() },
                        onToggleBlock = { userProfileViewModel.toggleBlock() },
                        onFilterTopicAuthor = if (openedFromCurrentTopic) {
                            { author ->
                                topicViewModel.setAuthorFilter(author)
                                userProfileViewModel.closeProfile()
                            }
                        } else {
                            null
                        },
                        onLoadPostsPage = { page -> userProfileViewModel.loadUserPostsPage(page) },
                        onOpenPostTarget = { url ->
                            when (val target = ForumParser.parseForumLink(url)) {
                                is ForumLinkTarget.Topic -> {
                                    userProfileViewModel.closeProfile()
                                    topicViewModel.openTopic(
                                        topicId = target.topicId,
                                        page = target.page,
                                        pushToBackStack = openDetail != null
                                    )
                                }
                                is ForumLinkTarget.Board -> {
                                    userProfileViewModel.closeProfile()
                                    topicViewModel.closeAllTopics()
                                    feedViewModel.selectBoard(
                                        boardId = target.boardId,
                                        switchToForumTab = true,
                                        page = target.page
                                    )
                                }
                                null -> if (url.isNotBlank()) {
                                    appStateStore.openInAppWebView(
                                        title = "查看帖子/影片",
                                        relativeOrFullUrl = url
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }

        // Layer 4: Compose Topic / PM Detail / PM Compose Modal
        if (feedState.showComposeTopic) {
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
                    ComposeTopicScreen(
                        boards = feedState.boards,
                        selectedBoardId = feedState.composeBoardId,
                        title = feedState.composeTitle,
                        body = feedState.composeBody,
                        isSubmitting = feedState.isSubmittingCompose,
                        error = feedState.composeError,
                        onSelectBoard = { feedViewModel.setComposeBoardId(it) },
                        onTitleChange = { feedViewModel.updateComposeTitle(it) },
                        onBodyChange = { feedViewModel.updateComposeBody(it) },
                        onCancel = { feedViewModel.closeComposeTopic() },
                        onPublish = {
                            feedViewModel.submitNewTopicNative { tid, bid, p ->
                                val bName = feedViewModel.uiState.value.boards.find { it.id == bid }?.name ?: "大众论坛"
                                topicViewModel.openTopic(tid, bid, p, bName)
                            }
                        }
                    )
                }
            }
        }

        if (pmDetail != null) {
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
                    PmDetailScreen(
                        detail = pmDetail,
                        isLoading = pmState.isLoadingPmDetail,
                        onBack = { pmViewModel.closePmDetail() },
                        onReply = { to, reSubject -> pmViewModel.openPmModal(to, reSubject) },
                        onDelete = { detail -> pmViewModel.deletePmDetail(detail) }
                    )
                }
            }
        }

        if (pmTarget != null) {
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
                    PmComposeModalScreen(
                        recipient = pmState.pmModalRecipientDraft,
                        subject = pmState.pmModalSubjectDraft,
                        body = pmState.pmModalBodyDraft,
                        isSending = pmState.isSendingPmModal,
                        error = pmState.pmModalError,
                        onRecipientChange = { pmViewModel.updatePmModalRecipientDraft(it) },
                        onSubjectChange = { pmViewModel.updatePmModalSubjectDraft(it) },
                        onBodyChange = { pmViewModel.updatePmModalBodyDraft(it) },
                        onBack = { pmViewModel.closePmModal() },
                        onSend = { pmViewModel.sendPmFromModal() }
                    )
                }
            }
        }

        // Layer 5: WebView Modal on top of everything
        if (webTask != null) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = IosColors.Background
            ) {
                WebViewModalScreen(
                    task = webTask,
                    sessionStore = appStateStore.sessionStore,
                    onClose = { msg, capturedHtml, finalUrl ->
                        appStateStore.closeWebViewTask(msg, capturedHtml, finalUrl)
                    }
                )
            }
        }

        // Layer 6: Global Snackbar visible over ALL layers
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 68.dp, start = 16.dp, end = 16.dp)
        )

        val updateState = sessionState.updateState
        val availableRelease = updateState.availableRelease
        if (updateState.showDialog && availableRelease != null) {
            AlertDialog(
                onDismissRequest = {
                    if (!updateState.isDownloading && !updateState.isInstalling) {
                        appStateStore.dismissUpdateDialog()
                    }
                },
                containerColor = IosColors.Surface,
                title = {
                    Text(
                        text = "发现新版本 v${availableRelease.versionName}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = IosColors.Label
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "当前版本：v${BuildConfig.VERSION_NAME}",
                            color = IosColors.Muted,
                            fontSize = 12.sp
                        )
                        if (availableRelease.releaseNotes.isNotBlank()) {
                            Text(
                                text = availableRelease.releaseNotes,
                                color = IosColors.SecondaryLabel,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                        if (updateState.isDownloading) {
                            LinearProgressIndicator(
                                progress = { updateState.downloadProgress },
                                modifier = Modifier.fillMaxWidth(),
                                color = IosColors.Blue
                            )
                            val pct = (updateState.downloadProgress * 100).toInt()
                            val dlMb = updateState.downloadedBytes / (1024f * 1024f)
                            val totalMb = updateState.totalBytes / (1024f * 1024f)
                            val sizeLabel = if (totalMb > 0f) {
                                String.format(Locale.getDefault(), "%.1f / %.1f MB (%d%%)", dlMb, totalMb, pct)
                            } else {
                                String.format(Locale.getDefault(), "已下载 %.1f MB", dlMb)
                            }
                            Text(sizeLabel, color = IosColors.Muted, fontSize = 12.sp)
                        } else if (updateState.isInstalling) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = IosColors.Green
                            )
                            Text("正在通过 Root 静默覆盖安装并重启...", color = IosColors.Blue, fontSize = 12.sp)
                        }
                        if (!updateState.installError.isNullOrBlank()) {
                            Text(
                                text = updateState.installError,
                                color = IosColors.Red,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !updateState.isDownloading && !updateState.isInstalling,
                        onClick = { appStateStore.downloadAndInstallUpdate(appContext) }
                    ) {
                        Text(
                            text = when {
                                updateState.isDownloading -> "下载中..."
                                updateState.isInstalling -> "安装中..."
                                sessionState.rootSilentInstall -> "下载并 Root 安装"
                                else -> "下载并安装"
                            },
                            color = IosColors.Blue,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                },
                dismissButton = {
                    if (!updateState.isDownloading && !updateState.isInstalling) {
                        TextButton(onClick = { appStateStore.dismissUpdateDialog() }) {
                            Text("稍后再说", color = IosColors.Muted)
                        }
                    }
                }
            )
        }
    }
}

private data class TabItem(
    val tab: MainTab,
    val label: String,
    val icon: ImageVector
)

@Composable
private fun IosBottomTabBar(
    activeTab: MainTab,
    unreadPmCount: Int,
    onSelect: (MainTab) -> Unit
) {
    val tabs = listOf(
        TabItem(MainTab.FORUM, "论坛", Icons.Rounded.Forum),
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
