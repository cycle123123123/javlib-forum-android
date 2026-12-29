package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.ComboLookupKind
import com.javlib.forum.data.model.ComboLookupOption
import com.javlib.forum.data.model.ComboSearchDraft
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.data.model.VideoDetail
import com.javlib.forum.data.model.VideoFavoriteType
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.data.model.VideoSearchResult
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

enum class CatalogOverlayKind {
    SUB_LIST,
    VIDEO
}

data class CatalogSubListState(
    val target: CatalogListTarget,
    val mode: Int = 1,
    val page: VideoListPage? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isCloudflareError: Boolean = false,
    val entryId: String = UUID.randomUUID().toString()
)

data class VideoDetailState(
    val videoId: String,
    val initialTitle: String = "",
    val initialCode: String = "",
    val detail: VideoDetail? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isCloudflareError: Boolean = false,
    val activeFavoriteAction: VideoFavoriteType? = null,
    val isSubmittingRating: Boolean = false,
    val commentsLoadedPage: Int = 0,
    val commentsHasMore: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val reviewsLoadedPage: Int = 0,
    val reviewsHasMore: Boolean = false,
    val isLoadingMoreReviews: Boolean = false,
    val allLanguagesComments: Boolean = false,
    val entryId: String = UUID.randomUUID().toString()
)

data class CatalogUiState(
    val activeSection: CatalogSection = CatalogSection.NEW_RELEASE,
    val sectionMode: Int = 1,
    val videoListPage: VideoListPage? = null,
    val genreGroups: List<GenreGroup> = emptyList(),
    val starRankingPage: StarListPage? = null,
    val starPrefix: String = "A",
    val starDirectoryPage: StarListPage? = null,
    val searchType: CatalogSearchType = CatalogSearchType.BY_ID,
    val searchKeyword: String = "",
    val searchHistory: List<String> = emptyList(),
    val isSubmittingSearch: Boolean = false,
    val comboDraft: ComboSearchDraft = ComboSearchDraft(),
    val comboLookupKind: ComboLookupKind? = null,
    val comboLookupResults: List<ComboLookupOption> = emptyList(),
    val isLookingUpCombo: Boolean = false,
    val isLoadingMain: Boolean = false,
    val mainError: String? = null,
    val mainIsCloudflareError: Boolean = false,
    val subListStack: List<CatalogSubListState> = emptyList(),
    val videoDetailStack: List<VideoDetailState> = emptyList(),
    val overlayStack: List<CatalogOverlayKind> = emptyList(),
    val hasLoadedInitial: Boolean = false
) {
    val activeSubList: CatalogSubListState? get() = subListStack.lastOrNull()
    val activeVideoDetail: VideoDetailState? get() = videoDetailStack.lastOrNull()
    val topOverlay: CatalogOverlayKind? get() = overlayStack.lastOrNull()
}

internal fun CatalogUiState.pushSubListState(entry: CatalogSubListState): CatalogUiState = copy(
    subListStack = subListStack + entry,
    overlayStack = overlayStack + CatalogOverlayKind.SUB_LIST
)

internal fun CatalogUiState.pushVideoDetailState(entry: VideoDetailState): CatalogUiState = copy(
    videoDetailStack = videoDetailStack + entry,
    overlayStack = overlayStack + CatalogOverlayKind.VIDEO
)

internal fun CatalogUiState.popTopOverlay(): CatalogUiState {
    val top = overlayStack.lastOrNull() ?: return this
    return when (top) {
        CatalogOverlayKind.SUB_LIST -> copy(
            subListStack = subListStack.dropLast(1),
            overlayStack = overlayStack.dropLast(1)
        )
        CatalogOverlayKind.VIDEO -> copy(
            videoDetailStack = videoDetailStack.dropLast(1),
            overlayStack = overlayStack.dropLast(1)
        )
    }
}

internal fun CatalogUiState.replaceDirectDetail(detail: VideoDetail): CatalogUiState {
    // Only replace when the top overlay is still the pending search SUB_LIST.
    if (overlayStack.lastOrNull() != CatalogOverlayKind.SUB_LIST || subListStack.isEmpty()) {
        return this
    }
    return copy(
        subListStack = subListStack.dropLast(1),
        overlayStack = overlayStack.dropLast(1)
    ).pushVideoDetailState(
        VideoDetailState(
            videoId = detail.videoId,
            initialTitle = detail.title,
            initialCode = detail.code,
            detail = detail,
            isLoading = false,
            error = null,
            isCloudflareError = false,
            commentsHasMore = detail.hasMoreComments,
            reviewsHasMore = detail.hasMoreReviews
        )
    )
}

internal fun CatalogUiState.withSearchHistoryAdded(keyword: String, maxItems: Int = 10): CatalogUiState {
    val clean = keyword.trim()
    if (clean.isEmpty()) return this
    val next = listOf(clean) + searchHistory.filterNot { it.equals(clean, ignoreCase = true) }
    return copy(searchHistory = next.take(maxItems))
}

internal fun CatalogUiState.forNewSite(): CatalogUiState = CatalogUiState(
    activeSection = activeSection,
    searchType = searchType,
    starPrefix = starPrefix,
    searchHistory = searchHistory
)

class CatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val catalogRepo = app.catalogRepository
    private val appStateStore = app.appStateStore

    private val _uiState = MutableStateFlow(
        CatalogUiState(
            searchHistory = app.sessionStore.loadCatalogSearchHistory()
        )
    )
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private val mainGen = AtomicLong(0L)
    private val subListGen = AtomicLong(0L)
    private val detailGen = AtomicLong(0L)

    private var mainJob: Job? = null
    private var subListJob: Job? = null
    private var detailJob: Job? = null

    fun ensureInitialLoad() {
        val current = _uiState.value
        if (!current.hasLoadedInitial && !current.isLoadingMain) {
            loadActiveSection(page = 1, forceRefresh = false)
        }
    }

    fun selectSection(section: CatalogSection) {
        val current = _uiState.value
        if (current.activeSection == section && current.hasLoadedInitial && !current.isLoadingMain && current.mainError == null) {
            return
        }
        _uiState.update {
            it.copy(
                activeSection = section,
                sectionMode = 1,
                videoListPage = if (section.hasModeToggle) null else it.videoListPage,
                starRankingPage = if (section == CatalogSection.STAR_RANKING) null else it.starRankingPage,
                starDirectoryPage = if (section == CatalogSection.STAR_DIRECTORY) null else it.starDirectoryPage,
                mainError = null,
                mainIsCloudflareError = false
            )
        }
        if (section == CatalogSection.ADVANCED_SEARCH) {
            mainJob?.cancel()
            mainGen.incrementAndGet()
            _uiState.update { it.copy(isLoadingMain = false, hasLoadedInitial = true) }
            if (_uiState.value.genreGroups.isEmpty()) {
                viewModelScope.launch {
                    runCatching { catalogRepo.fetchGenres(forceRefresh = false) }
                        .onSuccess { groups ->
                            _uiState.update {
                                if (it.genreGroups.isEmpty()) it.copy(genreGroups = groups) else it
                            }
                        }
                }
            }
            return
        }
        loadActiveSection(page = 1, forceRefresh = false)
    }

    fun selectSectionMode(mode: Int) {
        val current = _uiState.value
        if (!current.activeSection.hasModeToggle || current.sectionMode == mode) return
        _uiState.update {
            it.copy(
                sectionMode = mode,
                videoListPage = null,
                mainError = null,
                mainIsCloudflareError = false
            )
        }
        loadActiveSection(page = 1, forceRefresh = true)
    }

    fun loadSectionPage(page: Int) {
        loadActiveSection(page = page.coerceAtLeast(1), forceRefresh = true)
    }

    fun refreshActiveSection() {
        val current = _uiState.value
        val page = when (current.activeSection) {
            CatalogSection.STAR_RANKING -> current.starRankingPage?.currentPage ?: 1
            CatalogSection.STAR_DIRECTORY -> current.starDirectoryPage?.currentPage ?: 1
            CatalogSection.GENRES, CatalogSection.ADVANCED_SEARCH -> 1
            else -> current.videoListPage?.currentPage ?: 1
        }
        loadActiveSection(page = page, forceRefresh = true)
    }

    fun selectStarPrefix(prefix: String) {
        val normalized = prefix.trim().uppercase().take(1).ifEmpty { "A" }
        _uiState.update {
            it.copy(
                starPrefix = normalized,
                starDirectoryPage = null,
                mainError = null,
                mainIsCloudflareError = false
            )
        }
        loadActiveSection(page = 1, forceRefresh = true)
    }

    fun updateSearchType(type: CatalogSearchType) {
        _uiState.update { it.copy(searchType = type) }
    }

    fun updateSearchKeyword(keyword: String) {
        _uiState.update { it.copy(searchKeyword = keyword) }
    }

    fun submitSearch() {
        val current = _uiState.value
        val kw = current.searchKeyword.trim()
        if (kw.isEmpty()) {
            appStateStore.showSnack("请输入识别码或关键词")
            return
        }
        val searchType = current.searchType
        if (searchType.simpleAjaxType == null) {
            var updatedHistory: List<String>? = null
            _uiState.update { state ->
                state.withSearchHistoryAdded(kw).also { updatedHistory = it.searchHistory }
            }
            updatedHistory?.let(app.sessionStore::saveCatalogSearchHistory)
            openSubList(CatalogListTarget.Search(searchType, kw))
            return
        }
        if (kw.length < 2) {
            appStateStore.showSnack("请至少输入 2 个字符")
            return
        }
        if (current.isSubmittingSearch) return
        _uiState.update { it.copy(isSubmittingSearch = true) }
        viewModelScope.launch {
            try {
                val resolved = catalogRepo.submitSimpleSearch(searchType, kw)
                var updatedHistory: List<String>? = null
                _uiState.update { state ->
                    state.copy(isSubmittingSearch = false).withSearchHistoryAdded(kw).also {
                        updatedHistory = it.searchHistory
                    }
                }
                updatedHistory?.let(app.sessionStore::saveCatalogSearchHistory)
                openSubList(resolved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.showSnack(e.message ?: "请先登录")
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "搜索失败，请稍后重试")
            }
        }
    }

    fun searchFromHistory(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        _uiState.update { it.copy(searchKeyword = kw) }
        submitSearch()
    }

    fun updateComboDraft(transform: (ComboSearchDraft) -> ComboSearchDraft) {
        _uiState.update { it.copy(comboDraft = transform(it.comboDraft)) }
    }

    fun resetComboDraft() {
        _uiState.update {
            it.copy(
                comboDraft = ComboSearchDraft(),
                comboLookupKind = null,
                comboLookupResults = emptyList(),
                isLookingUpCombo = false
            )
        }
    }

    fun clearComboLookup() {
        _uiState.update {
            it.copy(
                comboLookupKind = null,
                comboLookupResults = emptyList(),
                isLookingUpCombo = false
            )
        }
    }

    fun lookupComboOptions(kind: ComboLookupKind, query: String) {
        val clean = query.trim()
        if (clean.length < 2) {
            appStateStore.showSnack("请至少输入 2 个字符后再查找")
            return
        }
        _uiState.update {
            it.copy(
                comboLookupKind = kind,
                comboLookupResults = emptyList(),
                isLookingUpCombo = true
            )
        }
        viewModelScope.launch {
            try {
                val results = catalogRepo.lookupComboOptions(kind, clean)
                _uiState.update {
                    if (it.comboLookupKind == kind) {
                        it.copy(comboLookupResults = results, isLookingUpCombo = false)
                    } else {
                        it
                    }
                }
                if (results.isEmpty()) {
                    appStateStore.showSnack("未找到匹配的${kind.label}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLookingUpCombo = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                _uiState.update { it.copy(isLookingUpCombo = false) }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "查找失败，请重试")
            }
        }
    }

    fun submitComboSearch(onStarted: () -> Unit = {}) {
        val current = _uiState.value
        val draft = current.comboDraft
        if (!draft.hasAnyCriteria()) {
            appStateStore.showSnack("请至少设置一项筛选条件")
            return
        }
        if (current.isSubmittingSearch) return
        _uiState.update { it.copy(isSubmittingSearch = true) }
        viewModelScope.launch {
            try {
                val resolved = catalogRepo.submitComboSearch(draft)
                _uiState.update { it.copy(isSubmittingSearch = false) }
                onStarted()
                openSubList(resolved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.showSnack(e.message ?: "请先登录")
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmittingSearch = false) }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "多重筛选失败，请稍后重试")
            }
        }
    }

    fun clearSearchHistory() {
        _uiState.update { it.copy(searchHistory = emptyList()) }
        app.sessionStore.saveCatalogSearchHistory(emptyList())
    }

    fun reloadSearchHistory() {
        val reloaded = app.sessionStore.loadCatalogSearchHistory()
        _uiState.update { it.copy(searchHistory = reloaded) }
    }

    fun loadActiveSection(page: Int = 1, forceRefresh: Boolean = false) {
        val current = _uiState.value
        val section = current.activeSection
        if (section == CatalogSection.ADVANCED_SEARCH) return
        if (section == CatalogSection.GENRES && !forceRefresh && current.genreGroups.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    isLoadingMain = false,
                    mainError = null,
                    mainIsCloudflareError = false,
                    hasLoadedInitial = true
                )
            }
            return
        }

        mainJob?.cancel()
        val gen = mainGen.incrementAndGet()
        val mode = current.sectionMode
        val prefix = current.starPrefix

        _uiState.update { it.copy(isLoadingMain = true, mainError = null, mainIsCloudflareError = false) }
        mainJob = viewModelScope.launch {
            try {
                when (section) {
                    CatalogSection.GENRES -> {
                        val groups = catalogRepo.fetchGenres(forceRefresh = forceRefresh)
                        if (mainGen.get() == gen) {
                            _uiState.update {
                                it.copy(
                                    genreGroups = groups,
                                    isLoadingMain = false,
                                    mainError = null,
                                    mainIsCloudflareError = false,
                                    hasLoadedInitial = true
                                )
                            }
                        }
                    }
                    CatalogSection.STAR_RANKING -> {
                        val result = catalogRepo.fetchStarRanking(page = page)
                        if (mainGen.get() == gen) {
                            _uiState.update {
                                it.copy(
                                    starRankingPage = result,
                                    isLoadingMain = false,
                                    mainError = null,
                                    mainIsCloudflareError = false,
                                    hasLoadedInitial = true
                                )
                            }
                        }
                    }
                    CatalogSection.STAR_DIRECTORY -> {
                        val result = catalogRepo.fetchStarDirectory(prefix = prefix, page = page)
                        if (mainGen.get() == gen) {
                            _uiState.update {
                                it.copy(
                                    starDirectoryPage = result,
                                    isLoadingMain = false,
                                    mainError = null,
                                    mainIsCloudflareError = false,
                                    hasLoadedInitial = true
                                )
                            }
                        }
                    }
                    CatalogSection.ADVANCED_SEARCH -> Unit
                    else -> {
                        val result = catalogRepo.fetchSectionVideos(section = section, mode = mode, page = page)
                        if (mainGen.get() == gen) {
                            _uiState.update {
                                it.copy(
                                    videoListPage = result,
                                    isLoadingMain = false,
                                    mainError = null,
                                    mainIsCloudflareError = false,
                                    hasLoadedInitial = true
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (mainGen.get() == gen) {
                    _uiState.update {
                        it.copy(
                            isLoadingMain = false,
                            mainError = e.message ?: "需要完成安全验证",
                            mainIsCloudflareError = true
                        )
                    }
                    appStateStore.openCloudflareWebView(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (mainGen.get() == gen) {
                    _uiState.update {
                        it.copy(
                            isLoadingMain = false,
                            mainError = e.message ?: "请先登录",
                            mainIsCloudflareError = false
                        )
                    }
                    appStateStore.openLoginWebView()
                }
            } catch (e: Exception) {
                if (mainGen.get() == gen) {
                    _uiState.update {
                        it.copy(
                            isLoadingMain = false,
                            mainError = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载失败，请重试",
                            mainIsCloudflareError = false
                        )
                    }
                }
            }
        }
    }

    fun openSubList(target: CatalogListTarget) {
        val entry = CatalogSubListState(
            target = target,
            mode = 1,
            page = null,
            isLoading = true,
            error = null,
            isCloudflareError = false
        )
        suspendTopOverlayLoad()
        _uiState.update { it.pushSubListState(entry) }
        loadTopSubList(page = 1, mode = 1, clearPage = false)
    }

    fun loadSubListPage(page: Int) {
        val top = _uiState.value.activeSubList ?: return
        loadTopSubList(page = page.coerceAtLeast(1), mode = top.mode, clearPage = false)
    }

    fun selectSubListMode(mode: Int) {
        val top = _uiState.value.activeSubList ?: return
        if (!top.target.supportsMode || top.mode == mode) return
        loadTopSubList(page = 1, mode = mode, clearPage = true)
    }

    fun refreshSubList() {
        val top = _uiState.value.activeSubList ?: return
        loadTopSubList(page = top.page?.currentPage ?: 1, mode = top.mode, clearPage = false)
    }

    private fun updateTopSubList(transform: (CatalogSubListState) -> CatalogSubListState) {
        _uiState.update { state ->
            if (state.subListStack.isEmpty()) return@update state
            val updated = state.subListStack.toMutableList()
            val lastIdx = updated.lastIndex
            updated[lastIdx] = transform(updated[lastIdx])
            state.copy(subListStack = updated)
        }
    }

    private fun isExpectedSubListOnTop(expectedDepth: Int): Boolean {
        val s = _uiState.value
        return s.topOverlay == CatalogOverlayKind.SUB_LIST && s.subListStack.size == expectedDepth
    }

    private fun loadTopSubList(page: Int, mode: Int, clearPage: Boolean) {
        if (_uiState.value.topOverlay != CatalogOverlayKind.SUB_LIST) return
        val target = _uiState.value.activeSubList?.target ?: return
        val expectedDepth = _uiState.value.subListStack.size
        subListJob?.cancel()
        val gen = subListGen.incrementAndGet()

        updateTopSubList {
            it.copy(
                mode = mode,
                page = if (clearPage) null else it.page,
                isLoading = true,
                error = null,
                isCloudflareError = false
            )
        }
        subListJob = viewModelScope.launch {
            try {
                when (val result = catalogRepo.fetchTargetVideos(target = target, mode = mode, page = page)) {
                    is VideoSearchResult.DirectDetail -> {
                        if (subListGen.get() == gen && isExpectedSubListOnTop(expectedDepth)) {
                            appStateStore.recordVideoHistory(result.detail)
                            _uiState.update { it.replaceDirectDetail(result.detail) }
                        }
                    }
                    is VideoSearchResult.ListResult -> {
                        if (subListGen.get() == gen && isExpectedSubListOnTop(expectedDepth)) {
                            updateTopSubList {
                                it.copy(
                                    mode = mode,
                                    page = result.page,
                                    isLoading = false,
                                    error = null,
                                    isCloudflareError = false
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (subListGen.get() == gen && isExpectedSubListOnTop(expectedDepth)) {
                    updateTopSubList {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "需要完成安全验证",
                            isCloudflareError = true
                        )
                    }
                    appStateStore.openCloudflareWebView(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (subListGen.get() == gen && isExpectedSubListOnTop(expectedDepth)) {
                    updateTopSubList {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "请先登录",
                            isCloudflareError = false
                        )
                    }
                    appStateStore.openLoginWebView()
                }
            } catch (e: Exception) {
                if (subListGen.get() == gen && isExpectedSubListOnTop(expectedDepth)) {
                    updateTopSubList {
                        it.copy(
                            isLoading = false,
                            error = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载失败，请重试",
                            isCloudflareError = false
                        )
                    }
                }
            }
        }
    }

    fun openVideo(videoId: String, initialCode: String = "", initialTitle: String = "") {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return
        suspendTopOverlayLoad()
        val entry = VideoDetailState(
            videoId = cleanId,
            initialCode = initialCode,
            initialTitle = initialTitle,
            detail = null,
            isLoading = true,
            error = null,
            isCloudflareError = false
        )
        _uiState.update { it.pushVideoDetailState(entry) }
        loadTopVideoDetail()
    }

    fun refreshCurrentVideo() {
        if (_uiState.value.activeVideoDetail == null) return
        loadTopVideoDetail()
    }

    fun loadMoreComments() {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val detail = top.detail ?: return
        if (top.isLoadingMoreComments || !top.commentsHasMore) return
        val expectedDepth = _uiState.value.videoDetailStack.size
        val nextPage = top.commentsLoadedPage + 1
        val allLang = top.allLanguagesComments
        updateTopVideoDetail { it.copy(isLoadingMoreComments = true) }
        viewModelScope.launch {
            try {
                val res = catalogRepo.fetchVideoCommentsPage(
                    videoId = detail.videoId,
                    page = nextPage,
                    allLanguages = allLang
                )
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { state ->
                        val cur = state.detail ?: return@updateTopVideoDetail state
                        val merged = if (nextPage == 1) {
                            res.items
                        } else {
                            (cur.comments + res.items).distinctBy { Triple(it.author, it.date, it.content) }
                        }
                        state.copy(
                            detail = cur.copy(comments = merged),
                            commentsLoadedPage = nextPage,
                            commentsHasMore = res.hasNextPage,
                            isLoadingMoreComments = false
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isLoadingMoreComments = false) }
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isLoadingMoreComments = false) }
                }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "加载更多评论失败")
            }
        }
    }

    fun loadMoreReviews() {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val detail = top.detail ?: return
        if (top.isLoadingMoreReviews || !top.reviewsHasMore) return
        val expectedDepth = _uiState.value.videoDetailStack.size
        val nextPage = top.reviewsLoadedPage + 1
        val allLang = top.allLanguagesComments
        updateTopVideoDetail { it.copy(isLoadingMoreReviews = true) }
        viewModelScope.launch {
            try {
                val res = catalogRepo.fetchVideoReviewsPage(
                    videoId = detail.videoId,
                    page = nextPage,
                    allLanguages = allLang
                )
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { state ->
                        val cur = state.detail ?: return@updateTopVideoDetail state
                        val merged = if (nextPage == 1) {
                            res.items
                        } else {
                            (cur.reviews + res.items).distinctBy { Triple(it.author, it.date, it.content) }
                        }
                        state.copy(
                            detail = cur.copy(reviews = merged),
                            reviewsLoadedPage = nextPage,
                            reviewsHasMore = res.hasNextPage,
                            isLoadingMoreReviews = false
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isLoadingMoreReviews = false) }
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isLoadingMoreReviews = false) }
                }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "加载更多影评失败")
            }
        }
    }

    fun toggleAllLanguagesComments() {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val detail = top.detail ?: return
        if (top.isLoadingMoreComments || top.isLoadingMoreReviews) return
        val expectedDepth = _uiState.value.videoDetailStack.size
        val nextAllLang = !top.allLanguagesComments
        updateTopVideoDetail {
            it.copy(
                allLanguagesComments = nextAllLang,
                isLoadingMoreComments = true,
                isLoadingMoreReviews = true
            )
        }
        viewModelScope.launch {
            try {
                val reviewsRes = catalogRepo.fetchVideoReviewsPage(
                    videoId = detail.videoId,
                    page = 1,
                    allLanguages = nextAllLang
                )
                val commentsRes = catalogRepo.fetchVideoCommentsPage(
                    videoId = detail.videoId,
                    page = 1,
                    allLanguages = nextAllLang
                )
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { state ->
                        val cur = state.detail ?: return@updateTopVideoDetail state
                        state.copy(
                            detail = cur.copy(
                                reviews = reviewsRes.items,
                                comments = commentsRes.items
                            ),
                            reviewsLoadedPage = 1,
                            reviewsHasMore = reviewsRes.hasNextPage,
                            commentsLoadedPage = 1,
                            commentsHasMore = commentsRes.hasNextPage,
                            isLoadingMoreReviews = false,
                            isLoadingMoreComments = false
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail {
                        it.copy(isLoadingMoreReviews = false, isLoadingMoreComments = false)
                    }
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail {
                        it.copy(isLoadingMoreReviews = false, isLoadingMoreComments = false)
                    }
                }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "切换语言失败")
            }
        }
    }

    fun toggleVideoFavorite(type: VideoFavoriteType) {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val detail = top.detail ?: return
        if (top.activeFavoriteAction != null) return
        val expectedDepth = _uiState.value.videoDetailStack.size
        val targetId = detail.ajaxId.ifBlank { detail.videoId }
        val currentlyMarked = detail.userStatus.isMarked(type)
        val nextMarked = !currentlyMarked

        updateTopVideoDetail { it.copy(activeFavoriteAction = type) }
        viewModelScope.launch {
            try {
                catalogRepo.toggleVideoFavoriteStatus(
                    ajaxId = targetId,
                    type = type,
                    currentlyMarked = currentlyMarked
                )
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { state ->
                        val curDetail = state.detail ?: return@updateTopVideoDetail state
                        state.copy(
                            detail = curDetail.copy(
                                userStatus = curDetail.userStatus.withToggled(type, nextMarked)
                            ),
                            activeFavoriteAction = null
                        )
                    }
                    appStateStore.showSnack(
                        if (nextMarked) "已标记为${type.label}" else "已取消${type.label}"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(activeFavoriteAction = null) }
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(activeFavoriteAction = null) }
                }
                appStateStore.showSnack(e.message ?: "请先登录")
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(activeFavoriteAction = null) }
                }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试")
            }
        }
    }

    fun submitVideoRating(score: Int) {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val detail = top.detail ?: return
        if (top.isSubmittingRating) return
        val safeScore = score.coerceIn(1, 10)
        val expectedDepth = _uiState.value.videoDetailStack.size
        val targetId = detail.ajaxId.ifBlank { detail.videoId }

        updateTopVideoDetail { it.copy(isSubmittingRating = true) }
        viewModelScope.launch {
            try {
                val updatedScore = catalogRepo.submitVideoRating(targetId, safeScore)
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { state ->
                        val curDetail = state.detail ?: return@updateTopVideoDetail state
                        state.copy(
                            detail = curDetail.copy(
                                score = updatedScore ?: curDetail.score,
                                userStatus = curDetail.userStatus.copy(userScore = safeScore)
                            ),
                            isSubmittingRating = false
                        )
                    }
                    appStateStore.showSnack("已提交评分：$safeScore 分")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isSubmittingRating = false) }
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isSubmittingRating = false) }
                }
                appStateStore.showSnack(e.message ?: "请先登录")
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                if (isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail { it.copy(isSubmittingRating = false) }
                }
                appStateStore.showSnack(e.message?.takeIf { it.isNotBlank() } ?: "评分失败，请稍后重试")
            }
        }
    }

    private fun updateTopVideoDetail(transform: (VideoDetailState) -> VideoDetailState) {
        _uiState.update { state ->
            if (state.videoDetailStack.isEmpty()) return@update state
            val updated = state.videoDetailStack.toMutableList()
            val lastIdx = updated.lastIndex
            updated[lastIdx] = transform(updated[lastIdx])
            state.copy(videoDetailStack = updated)
        }
    }

    private fun isExpectedVideoOnTop(expectedDepth: Int): Boolean {
        val s = _uiState.value
        return s.topOverlay == CatalogOverlayKind.VIDEO && s.videoDetailStack.size == expectedDepth
    }

    private fun loadTopVideoDetail() {
        if (_uiState.value.topOverlay != CatalogOverlayKind.VIDEO) return
        val top = _uiState.value.activeVideoDetail ?: return
        val expectedDepth = _uiState.value.videoDetailStack.size
        detailJob?.cancel()
        val gen = detailGen.incrementAndGet()

        updateTopVideoDetail { it.copy(isLoading = true, error = null, isCloudflareError = false) }
        detailJob = viewModelScope.launch {
            try {
                val detail = catalogRepo.fetchVideoDetail(top.videoId)
                if (detailGen.get() == gen && isExpectedVideoOnTop(expectedDepth)) {
                    appStateStore.recordVideoHistory(detail)
                    updateTopVideoDetail {
                        it.copy(
                            detail = detail,
                            initialCode = detail.code.ifBlank { it.initialCode },
                            initialTitle = detail.title.ifBlank { it.initialTitle },
                            isLoading = false,
                            error = null,
                            isCloudflareError = false,
                            commentsLoadedPage = 0,
                            commentsHasMore = detail.hasMoreComments,
                            reviewsLoadedPage = 0,
                            reviewsHasMore = detail.hasMoreReviews,
                            allLanguagesComments = false
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (detailGen.get() == gen && isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "需要完成安全验证",
                            isCloudflareError = true
                        )
                    }
                    appStateStore.openCloudflareWebView(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (detailGen.get() == gen && isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail {
                        it.copy(
                            isLoading = false,
                            error = e.message ?: "请先登录",
                            isCloudflareError = false
                        )
                    }
                    appStateStore.openLoginWebView()
                }
            } catch (e: Exception) {
                if (detailGen.get() == gen && isExpectedVideoOnTop(expectedDepth)) {
                    updateTopVideoDetail {
                        it.copy(
                            isLoading = false,
                            error = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载失败，请重试",
                            isCloudflareError = false
                        )
                    }
                }
            }
        }
    }

    private fun suspendTopOverlayLoad() {
        when (_uiState.value.topOverlay) {
            CatalogOverlayKind.SUB_LIST -> {
                subListGen.incrementAndGet()
                subListJob?.cancel()
                updateTopSubList { it.copy(isLoading = false) }
            }
            CatalogOverlayKind.VIDEO -> {
                detailGen.incrementAndGet()
                detailJob?.cancel()
                updateTopVideoDetail { it.copy(isLoading = false) }
            }
            null -> Unit
        }
    }

    fun closeTopOverlay() {
        suspendTopOverlayLoad()
        _uiState.update { it.popTopOverlay() }
        val restored = _uiState.value
        when (restored.topOverlay) {
            CatalogOverlayKind.SUB_LIST -> restored.activeSubList?.let {
                if (it.page == null && it.error == null) refreshSubList()
            }
            CatalogOverlayKind.VIDEO -> restored.activeVideoDetail?.let {
                if (it.detail == null && it.error == null) refreshCurrentVideo()
            }
            null -> Unit
        }
    }

    fun closeAllOverlays() {
        subListJob?.cancel()
        subListGen.incrementAndGet()
        detailJob?.cancel()
        detailGen.incrementAndGet()
        _uiState.update {
            it.copy(
                subListStack = emptyList(),
                videoDetailStack = emptyList(),
                overlayStack = emptyList()
            )
        }
    }

    fun resetForSiteChange() {
        mainJob?.cancel()
        subListJob?.cancel()
        detailJob?.cancel()
        mainGen.incrementAndGet()
        subListGen.incrementAndGet()
        detailGen.incrementAndGet()
        catalogRepo.onMirrorOrSessionChanged()
        _uiState.update { it.forNewSite() }
    }

    fun refreshActiveForSession() {
        val current = _uiState.value
        when (current.topOverlay) {
            CatalogOverlayKind.VIDEO -> refreshCurrentVideo()
            CatalogOverlayKind.SUB_LIST -> refreshSubList()
            null -> {
                if (current.activeSection != CatalogSection.ADVANCED_SEARCH) {
                    refreshActiveSection()
                }
            }
        }
    }
}
