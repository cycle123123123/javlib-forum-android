package com.javlib.forum

import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javlib.forum.data.network.ThemeMode
import com.javlib.forum.data.session.AppStateStore
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.ui.app.CatalogSubListLayer
import com.javlib.forum.ui.app.ComposeTopicLayer
import com.javlib.forum.ui.app.IosBottomTabBar
import com.javlib.forum.ui.app.MainTabContent
import com.javlib.forum.ui.app.PmComposeModalLayer
import com.javlib.forum.ui.app.PmDetailLayer
import com.javlib.forum.ui.app.SocialSubPageLayer
import com.javlib.forum.ui.app.TopicDetailLayer
import com.javlib.forum.ui.app.UserProfileLayer
import com.javlib.forum.ui.app.VideoDetailLayer
import com.javlib.forum.ui.screens.AppUpdateDialogHost
import com.javlib.forum.ui.screens.WebViewModalScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosLightTheme
import com.javlib.forum.ui.viewmodel.AccountViewModel
import com.javlib.forum.ui.viewmodel.CatalogOverlayKind
import com.javlib.forum.ui.viewmodel.CatalogViewModel
import com.javlib.forum.ui.viewmodel.FeedViewModel
import com.javlib.forum.ui.viewmodel.MainTab
import com.javlib.forum.ui.viewmodel.PmViewModel
import com.javlib.forum.ui.viewmodel.TopicViewModel
import com.javlib.forum.ui.viewmodel.UserProfileViewModel

class MainActivity : ComponentActivity() {
    private val feedViewModel: FeedViewModel by viewModels()
    private val catalogViewModel: CatalogViewModel by viewModels()
    private val topicViewModel: TopicViewModel by viewModels()
    private val pmViewModel: PmViewModel by viewModels()
    private val accountViewModel: AccountViewModel by viewModels()
    private val userProfileViewModel: UserProfileViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as JavLibApplication
        val appStateStore = app.appStateStore

        setContent {
            val themeMode by appStateStore.themeModeFlow.collectAsStateWithLifecycle(initialValue = app.sessionStore.themeMode)
            val systemDark = isSystemInDarkTheme()
            val darkMode = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            IosLightTheme(darkTheme = darkMode) {
                val bgArgb = IosColors.Background.toArgb()
                val glassArgb = IosColors.Glass.toArgb()
                LaunchedEffect(darkMode, bgArgb, glassArgb) {
                    enableEdgeToEdge(
                        statusBarStyle = if (darkMode) {
                            SystemBarStyle.dark(bgArgb)
                        } else {
                            SystemBarStyle.light(bgArgb, bgArgb)
                        },
                        navigationBarStyle = if (darkMode) {
                            SystemBarStyle.dark(glassArgb)
                        } else {
                            SystemBarStyle.light(glassArgb, glassArgb)
                        }
                    )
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
                        updateCoordinator = app.appUpdateCoordinator,
                        feedViewModel = feedViewModel,
                        catalogViewModel = catalogViewModel,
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
    updateCoordinator: AppUpdateCoordinator,
    feedViewModel: FeedViewModel,
    catalogViewModel: CatalogViewModel,
    topicViewModel: TopicViewModel,
    pmViewModel: PmViewModel,
    accountViewModel: AccountViewModel,
    userProfileViewModel: UserProfileViewModel
) {
    val sessionState by appStateStore.state.collectAsStateWithLifecycle()
    val feedState by feedViewModel.uiState.collectAsStateWithLifecycle()
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()
    val topicState by topicViewModel.uiState.collectAsStateWithLifecycle()
    val pmState by pmViewModel.uiState.collectAsStateWithLifecycle()
    val accountState by accountViewModel.uiState.collectAsStateWithLifecycle()
    val userProfileState by userProfileViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val saveableStateHolder = rememberSaveableStateHolder()
    val catalogEntryIds = catalogState.subListStack.map { it.entryId } + catalogState.videoDetailStack.map { it.entryId }
    var previousCatalogEntryIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(catalogEntryIds) {
        (previousCatalogEntryIds - catalogEntryIds.toSet()).forEach { saveableStateHolder.removeState(it) }
        previousCatalogEntryIds = catalogEntryIds
    }

    LaunchedEffect(updateCoordinator) {
        updateCoordinator.checkForUpdatesOnStartup()
    }

    LaunchedEffect(Unit) {
        appStateStore.refreshEvents.collect { event ->
            if (event.siteChanged) {
                feedViewModel.resetForSiteChange()
                catalogViewModel.resetForSiteChange()
            }
            if (event.refreshFeedOrTopic) {
                if (topicViewModel.uiState.value.openTopicDetail != null) {
                    topicViewModel.refreshCurrentTopic()
                    if (event.siteChanged) feedViewModel.refreshFeedForSession()
                } else {
                    feedViewModel.refreshFeedForSession()
                }
                val catNow = catalogViewModel.uiState.value
                if (feedViewModel.uiState.value.activeTab == MainTab.CATALOG ||
                    catNow.overlayStack.isNotEmpty()
                ) {
                    catalogViewModel.refreshActiveForSession()
                }
            }
            if (event.refreshPm) {
                catalogViewModel.cancelSearch()
                userProfileViewModel.refreshProfile()
                topicViewModel.onSessionChanged()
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

    val openBoard: (Int, Int) -> Unit = { boardId, page ->
        userProfileViewModel.closeProfile()
        topicViewModel.closeAllTopics()
        accountViewModel.closeSocialPage()
        feedViewModel.selectBoard(boardId, switchToForumTab = true, page = page)
    }

    val webTask = sessionState.webViewTask
    val pmTarget = pmState.pmModalRecipient
    val pmDetail = pmState.openPmDetail
    val activeUserProfile = userProfileState.activeUsername
    val socialPage = accountState.activeSocialPage
    val openDetail = topicState.openTopicDetail
    val catalogTopOverlay = catalogState.topOverlay

    var confirmDiscard by remember(pmTarget, feedState.showComposeTopic, webTask) { mutableStateOf(false) }
    val closeEditor: () -> Unit = {
        if (pmTarget != null) pmViewModel.closePmModal() else feedViewModel.closeComposeTopic()
    }
    val requestCloseEditor: () -> Unit = {
        val dirty = if (pmTarget != null) {
            pmState.hasEditedModal()
        } else {
            feedState.composeTitle.isNotEmpty() || feedState.composeBody.isNotEmpty()
        }
        val sending = if (pmTarget != null) pmState.isSendingPmModal else feedState.isSubmittingCompose
        if (dirty && !sending) confirmDiscard = true else closeEditor()
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            containerColor = IosColors.Surface,
            title = { Text("放弃未发送的内容？", color = IosColors.Label) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; closeEditor() }) {
                    Text("放弃", color = IosColors.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑", color = IosColors.Blue) }
            }
        )
    }

    // Back gesture handling in reverse Z-stack order (Layer 3.6 catalog overlays sit above Layer 3.5 profile)
    BackHandler(
        enabled = webTask != null ||
            pmTarget != null ||
            pmDetail != null ||
            feedState.showComposeTopic ||
            catalogTopOverlay != null ||
            activeUserProfile != null ||
            openDetail != null ||
            socialPage != null
    ) {
        when {
            webTask != null -> appStateStore.closeWebViewTask()
            pmTarget != null -> requestCloseEditor()
            pmDetail != null -> pmViewModel.closePmDetail()
            feedState.showComposeTopic -> requestCloseEditor()
            catalogTopOverlay != null -> catalogViewModel.closeTopOverlay()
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
                        catalogViewModel.closeAllOverlays()
                        topicViewModel.closeAllTopics()
                        accountViewModel.closeSocialPage()
                        feedViewModel.selectTab(tab)
                        when (tab) {
                            MainTab.CATALOG -> catalogViewModel.ensureInitialLoad()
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
                    MainTabContent(
                        activeTab = feedState.activeTab,
                        feedState = feedState,
                        catalogState = catalogState,
                        pmState = pmState,
                        sessionState = sessionState,
                        updateCoordinator = updateCoordinator,
                        feedViewModel = feedViewModel,
                        catalogViewModel = catalogViewModel,
                        pmViewModel = pmViewModel,
                        appStateStore = appStateStore,
                        onOpenAuthorProfile = { username -> userProfileViewModel.openUserProfile(username) },
                        onOpenTopic = { topicId, boardId, page, boardName ->
                            topicViewModel.openTopic(topicId, boardId, page, boardName)
                        },
                        onOpenSocial = { sub -> accountViewModel.openSocialPage(sub) },
                        onSwitchLanguage = { lang ->
                            feedViewModel.clearSearchDraft()
                            appStateStore.switchLanguage(lang)
                        }
                    )
                }
            }
        }

        // Layer 2: Social SubPages
        if (socialPage != null) {
            SocialSubPageLayer(
                socialPage = socialPage,
                accountState = accountState,
                accountViewModel = accountViewModel,
                onOpenUserProfile = { username -> userProfileViewModel.openUserProfile(username) },
                onPmUser = { username -> pmViewModel.openPmModal(username) },
                onOpenTopic = { topicId, page ->
                    topicViewModel.openTopic(topicId = topicId, page = page)
                },
                onOpenBoard = openBoard,
                mirrorHost = sessionState.mirrorHost,
                onOpenVideo = { videoId ->
                    catalogViewModel.openVideo(videoId = videoId)
                },
                onOpenWebView = { title, url -> appStateStore.openInAppWebView(title, url) }
            )
        }

        // Layer 3: Topic Detail
        if (openDetail != null) {
            TopicDetailLayer(
                openDetail = openDetail,
                topicState = topicState,
                currentUsername = if (sessionState.userProfile.loggedIn) sessionState.userProfile.username else "",
                textOnlyMode = sessionState.textOnlyMode,
                isBookmarked = sessionState.bookmarks.any { it.topicId == openDetail.topicId },
                followedAuthors = sessionState.followedAuthors,
                blockedAuthors = sessionState.blockedAuthors,
                httpClient = appStateStore.repository.httpClient,
                topicViewModel = topicViewModel,
                onOpenUserProfile = { author, fromTopicId ->
                    userProfileViewModel.openUserProfile(author, fromTopicId = fromTopicId)
                },
                onToggleBookmark = { appStateStore.toggleBookmark(openDetail) },
                onOpenWebView = { title, url ->
                    appStateStore.openInAppWebView(title = title, relativeOrFullUrl = url)
                },
                onOpenWebEdit = { postId ->
                    appStateStore.openInAppWebView(
                        title = "在网页中编辑楼层",
                        relativeOrFullUrl = "publictopic.php?id=${openDetail.topicId}&page=${openDetail.currentPage}#post_$postId",
                        refreshOnClose = true
                    )
                },
                onOpenBoard = openBoard,
                mirrorHost = sessionState.mirrorHost,
                onOpenVideo = { videoId ->
                    catalogViewModel.openVideo(videoId = videoId)
                },
                onPmUser = { author -> pmViewModel.openPmModal(author) },
                onCopyFeedback = { msg -> appStateStore.showSnack(msg) },
                onTopicDeleted = feedViewModel::refreshAfterTopicDeleted
            )
        }

        // Layer 3.5: Native User Profile (from Topic, Search, or FavUsers)
        if (activeUserProfile != null) {
            UserProfileLayer(
                userProfileState = userProfileState,
                openDetailTopicId = openDetail?.topicId,
                userProfileViewModel = userProfileViewModel,
                onPmUser = { username -> pmViewModel.openPmModal(username) },
                onFilterTopicAuthor = { author -> topicViewModel.setAuthorFilter(author) },
                onOpenTopic = { topicId, page, pushToBackStack ->
                    topicViewModel.openTopic(
                        topicId = topicId,
                        page = page,
                        pushToBackStack = pushToBackStack
                    )
                },
                onOpenBoard = openBoard,
                mirrorHost = sessionState.mirrorHost,
                onOpenVideo = { videoId ->
                    catalogViewModel.openVideo(videoId = videoId)
                },
                onOpenWebView = { title, url ->
                    appStateStore.openInAppWebView(title = title, relativeOrFullUrl = url)
                }
            )
        }

        // Layer 3.6: Catalog Sub-list & Video Detail overlays (interleaved by topOverlay)
        when (catalogTopOverlay) {
            CatalogOverlayKind.SUB_LIST -> catalogState.activeSubList?.let { sub ->
                saveableStateHolder.SaveableStateProvider(sub.entryId) {
                    CatalogSubListLayer(
                        state = sub,
                        textOnlyMode = sessionState.textOnlyMode,
                        catalogViewModel = catalogViewModel,
                        onOpenVerify = { appStateStore.openCloudflareWebView() }
                    )
                }
            }
            CatalogOverlayKind.VIDEO -> catalogState.activeVideoDetail?.let { detailState ->
                saveableStateHolder.SaveableStateProvider(detailState.entryId) {
                    VideoDetailLayer(
                        state = detailState,
                        textOnlyMode = sessionState.textOnlyMode,
                        httpClient = appStateStore.repository.httpClient,
                        mirrorHost = sessionState.mirrorHost,
                        isBookmarked = sessionState.videoBookmarks.any { it.videoId == detailState.videoId },
                        onToggleBookmark = { detailState.detail?.let { appStateStore.toggleVideoBookmark(it) } },
                        catalogViewModel = catalogViewModel,
                        onOpenWebView = { title, url ->
                            appStateStore.openInAppWebView(
                                title = title,
                                relativeOrFullUrl = url,
                                refreshOnClose = url.startsWith("?v=")
                            )
                        },
                        onOpenVerify = { appStateStore.openCloudflareWebView() },
                        onFeedback = { msg -> appStateStore.showSnack(msg) }
                    )
                }
            }
            null -> Unit
        }

        // Layer 4: Compose Topic / PM Detail / PM Compose Modal
        if (feedState.showComposeTopic) {
            ComposeTopicLayer(
                onCancel = requestCloseEditor,
                feedState = feedState,
                feedViewModel = feedViewModel,
                onTopicPublished = { tid, bid, p, bName ->
                    topicViewModel.openTopic(tid, bid, p, bName)
                }
            )
        }

        if (pmDetail != null) {
            PmDetailLayer(
                detail = pmDetail,
                isLoading = pmState.isLoadingPmDetail,
                pmViewModel = pmViewModel
            )
        }

        if (pmTarget != null) {
            PmComposeModalLayer(
                onBack = requestCloseEditor,
                pmState = pmState,
                pmViewModel = pmViewModel
            )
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

        AppUpdateDialogHost(updateCoordinator = updateCoordinator)
    }
}
