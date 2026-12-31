package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.UserPostsPage
import com.javlib.forum.data.model.UserPublicProfile
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ReadUnavailableException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class UserProfileUiState(
    val activeUsername: String? = null,
    val openedFromTopicId: Int? = null,
    val profile: UserPublicProfile? = null,
    val postsPage: UserPostsPage? = null,
    val postsVersion: Long = 0L,
    val isLoadingProfile: Boolean = false,
    val isLoadingPosts: Boolean = false,
    val profileError: String? = null,
    val postsError: String? = null,
    val isMutatingRelation: Boolean = false
)

internal data class UserProfileSessionKey(
    val mirrorHost: String = "",
    val languagePath: String = "",
    val loggedIn: Boolean = false,
    val accountUsername: String = "",
    val sessionGeneration: Long = 0L
) {
    fun isSameAs(other: UserProfileSessionKey): Boolean {
        if (sessionGeneration != other.sessionGeneration) return false
        if (mirrorHost != other.mirrorHost) return false
        if (languagePath != other.languagePath) return false
        if (loggedIn != other.loggedIn) return false
        if (loggedIn && !accountUsername.equals(other.accountUsername, ignoreCase = true)) return false
        return true
    }
}

class UserProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val coordinator = UserProfileCoordinator(
        scope = viewModelScope,
        fetchUserProfile = repository::fetchUserProfile,
        fetchUserPosts = repository::fetchUserPosts,
        getCachedTopicTitle = repository::getCachedTopicTitle,
        fetchTopicTitle = repository::fetchTopicTitle,
        followUser = repository::followUser,
        unfollowUser = repository::unfollowUser,
        blockUser = { username -> repository.blockUserByUsername(username) },
        unblockUser = { username -> repository.unblockUserByUsername(username) },
        getFollowedAuthors = { appStateStore.state.value.followedAuthors },
        getBlockedAuthors = { appStateStore.state.value.blockedAuthors },
        getSessionKey = {
            val s = appStateStore.state.value
            UserProfileSessionKey(
                mirrorHost = s.mirrorHost,
                languagePath = s.languagePath,
                loggedIn = s.userProfile.loggedIn,
                accountUsername = s.userProfile.username,
                sessionGeneration = appStateStore.currentSessionGeneration()
            )
        },
        onAddFollowedAuthor = appStateStore::addFollowedAuthor,
        onRemoveFollowedAuthor = appStateStore::removeFollowedAuthor,
        onAddBlockedAuthor = appStateStore::addBlockedAuthor,
        onRemoveBlockedAuthor = appStateStore::removeBlockedAuthor,
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack
    )

    val uiState: StateFlow<UserProfileUiState> = coordinator.uiState

    fun openUserProfile(username: String, fromTopicId: Int? = null) =
        coordinator.openUserProfile(username, fromTopicId)

    fun refreshProfile() = coordinator.refreshProfile()

    fun loadUserPostsPage(page: Int) = coordinator.loadUserPostsPage(page)

    fun onVisiblePosts(version: Long, indices: List<Int>) = coordinator.onVisiblePosts(version, indices)

    fun toggleFollow() = coordinator.toggleFollow()

    fun toggleBlock() = coordinator.toggleBlock()

    fun closeProfile() = coordinator.closeProfile()
}

internal class UserProfileCoordinator(
    private val scope: CoroutineScope,
    private val fetchUserProfile: suspend (username: String) -> UserPublicProfile,
    private val fetchUserPosts: suspend (username: String, page: Int) -> UserPostsPage,
    private val getCachedTopicTitle: (topicId: Int) -> String?,
    private val fetchTopicTitle: suspend (topicId: Int) -> String?,
    private val followUser: suspend (username: String) -> String,
    private val unfollowUser: suspend (username: String) -> Unit,
    private val blockUser: suspend (username: String) -> Unit,
    private val unblockUser: suspend (username: String) -> Unit,
    private val getFollowedAuthors: () -> Set<String>,
    private val getBlockedAuthors: () -> Set<String>,
    private val getSessionKey: () -> UserProfileSessionKey,
    private val onAddFollowedAuthor: (String) -> Unit,
    private val onRemoveFollowedAuthor: (String) -> Unit,
    private val onAddBlockedAuthor: (String) -> Unit,
    private val onRemoveBlockedAuthor: (String) -> Unit,
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit,
    private val titleResolveDelayMs: Long = 120L
) {
    private enum class RelationKind { FOLLOW, UNFOLLOW, BLOCK, UNBLOCK }

    private data class InFlightRelation(
        val id: Long,
        val session: UserProfileSessionKey,
        val usernameKey: String
    )

    private data class RelationOutcome(
        val session: UserProfileSessionKey,
        val committedAt: Long,
        val active: Boolean
    )

    private val _uiState = MutableStateFlow(UserProfileUiState())
    val uiState: StateFlow<UserProfileUiState> = _uiState.asStateFlow()

    private var profileJob: Job? = null
    private var postsJob: Job? = null
    private var resolveTitlesJob: Job? = null
    private val visiblePosts = MutableStateFlow<List<Int>>(emptyList())

    private val pageGeneration = AtomicLong(0L)
    private val postsGeneration = AtomicLong(0L)
    private val relationMutationSeq = AtomicLong(0L)
    private val relationVersion = AtomicLong(0L)

    private val inFlightRelations = ArrayList<InFlightRelation>()
    private val lastFollowOutcomes = HashMap<String, RelationOutcome>()
    private val lastBlockOutcomes = HashMap<String, RelationOutcome>()

    private fun normalizeUsername(username: String): String =
        username.trim().lowercase(Locale.ROOT)

    private fun isCurrentPage(originPageGen: Long): Boolean =
        pageGeneration.get() == originPageGen

    private fun isCurrentPosts(originPageGen: Long, originPostsGen: Long): Boolean =
        pageGeneration.get() == originPageGen && postsGeneration.get() == originPostsGen

    private fun hasInFlightMutation(session: UserProfileSessionKey, usernameKey: String?): Boolean {
        if (usernameKey.isNullOrBlank()) return false
        return inFlightRelations.any { it.usernameKey == usernameKey && it.session.isSameAs(session) }
    }

    private fun finishInFlight(mutationId: Long) {
        inFlightRelations.removeAll { it.id == mutationId }
    }

    private fun updateMutatingFlagIfMatching(
        originGen: Long,
        originSession: UserProfileSessionKey,
        targetKey: String
    ) {
        _uiState.update { state ->
            val stateSession = getSessionKey()
            val isSamePage = isCurrentPage(originGen)
            val sameActiveTarget = originSession.isSameAs(stateSession) &&
                state.activeUsername?.let { normalizeUsername(it) == targetKey } == true
            if (!isSamePage && !sameActiveTarget) {
                return@update state
            }
            val nextMutating = hasInFlightMutation(
                stateSession,
                state.activeUsername?.let(::normalizeUsername)
            )
            state.copy(isMutatingRelation = nextMutating)
        }
    }

    fun openUserProfile(username: String, fromTopicId: Int? = null) {
        val target = username.trim()
        if (target.isBlank()) return
        val openGen = pageGeneration.incrementAndGet()
        profileJob?.cancel()
        postsJob?.cancel()
        resolveTitlesJob?.cancel()
        visiblePosts.value = emptyList()

        val originSession = getSessionKey()
        val readStartRelationVersion = relationVersion.get()
        val targetKey = normalizeUsername(target)

        _uiState.update {
            UserProfileUiState(
                activeUsername = target,
                openedFromTopicId = fromTopicId,
                isLoadingProfile = true,
                isLoadingPosts = true,
                isMutatingRelation = hasInFlightMutation(originSession, targetKey)
            )
        }

        profileJob = scope.launch {
            try {
                val p = fetchUserProfile(target)
                if (!isCurrentPage(openGen)) return@launch
                val resolvedProfile = if (originSession.isSameAs(getSessionKey())) {
                    val userKey = normalizeUsername(p.username)
                    val followedOutcome = lastFollowOutcomes[userKey]
                        ?.takeIf { it.session.isSameAs(originSession) && readStartRelationVersion < it.committedAt }
                    val blockedOutcome = lastBlockOutcomes[userKey]
                        ?.takeIf { it.session.isSameAs(originSession) && readStartRelationVersion < it.committedAt }
                    val locallyFollowed = getFollowedAuthors().any {
                        it.equals(p.username, ignoreCase = true)
                    }
                    val locallyBlocked = getBlockedAuthors().any {
                        it.equals(p.username, ignoreCase = true)
                    }
                    p.copy(
                        isFollowed = followedOutcome?.active ?: (p.isFollowed || locallyFollowed),
                        isBlocked = blockedOutcome?.active ?: (p.isBlocked || locallyBlocked)
                    )
                } else {
                    _uiState.update { it.copy(isLoadingProfile = false, profile = null, profileError = "帐号已变化，请刷新") }
                    return@launch
                }
                _uiState.update { state ->
                    if (!isCurrentPage(openGen)) return@update state
                    state.copy(
                        profile = resolvedProfile,
                        isLoadingProfile = false,
                        profileError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentPage(openGen)) {
                    _uiState.update { state ->
                        if (!isCurrentPage(openGen)) state
                        else state.copy(isLoadingProfile = false, profileError = "需要通过 Cloudflare 验证")
                    }
                    if (originSession.isSameAs(getSessionKey())) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: Exception) {
                if (isCurrentPage(openGen)) {
                    _uiState.update { state ->
                        if (!isCurrentPage(openGen)) state
                        else state.copy(isLoadingProfile = false, profileError = e.message ?: "加载用户资料失败")
                    }
                }
            }
        }

        loadUserPostsPage(1)
    }

    fun refreshProfile() {
        val current = _uiState.value
        val target = current.activeUsername ?: return
        openUserProfile(target, current.openedFromTopicId)
    }

    fun loadUserPostsPage(page: Int) {
        val target = _uiState.value.activeUsername?.trim()?.takeIf { it.isNotBlank() } ?: return
        val originPageGen = pageGeneration.get()
        val originPostsGen = postsGeneration.incrementAndGet()
        postsJob?.cancel()
        resolveTitlesJob?.cancel()
        visiblePosts.value = emptyList()

        val originSession = getSessionKey()

        postsJob = scope.launch {
            _uiState.update { state ->
                if (!isCurrentPosts(originPageGen, originPostsGen)) state
                else state.copy(isLoadingPosts = true, postsError = null)
            }
            try {
                val rawPosts = fetchUserPosts(target, page)
                if (!isCurrentPosts(originPageGen, originPostsGen)) return@launch
                val sameSession = originSession.isSameAs(getSessionKey())
                if (!sameSession) {
                    _uiState.update { it.copy(isLoadingPosts = false, postsPage = null) }
                    return@launch
                }
                val enrichedItems = rawPosts.items.map { item ->
                    val id = item.missingTitleTopicId ?: return@map item
                    val title = getCachedTopicTitle(id)
                    if (title.isNullOrBlank()) item else item.copy(targetTitle = title, missingTitleTopicId = null)
                }
                val initialPage = rawPosts.copy(items = enrichedItems)
                _uiState.update { state ->
                    if (!isCurrentPosts(originPageGen, originPostsGen)) return@update state
                    state.copy(
                        postsPage = initialPage,
                        postsVersion = originPostsGen,
                        isLoadingPosts = false,
                        postsError = null
                    )
                }
                resolveMissingTopicTitles(initialPage, originPageGen, originPostsGen, originSession)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentPosts(originPageGen, originPostsGen)) {
                    _uiState.update { state ->
                        if (!isCurrentPosts(originPageGen, originPostsGen)) state
                        else state.copy(isLoadingPosts = false, postsError = "需要通过 Cloudflare 验证")
                    }
                    if (originSession.isSameAs(getSessionKey())) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: Exception) {
                if (isCurrentPosts(originPageGen, originPostsGen)) {
                    _uiState.update { state ->
                        if (!isCurrentPosts(originPageGen, originPostsGen)) state
                        else state.copy(isLoadingPosts = false, postsError = e.message ?: "加载历史发言失败")
                    }
                }
            }
        }
    }

    fun onVisiblePosts(version: Long, indices: List<Int>) {
        if (version == postsGeneration.get()) visiblePosts.value = indices
    }

    private fun resolveMissingTopicTitles(
        postsPage: UserPostsPage,
        originPageGen: Long,
        originPostsGen: Long,
        originSession: UserProfileSessionKey
    ) {
        val pending = postsPage.items.mapNotNull { it.missingTitleTopicId }.toMutableSet()
        if (pending.isEmpty()) return

        fun current() = isCurrentPosts(originPageGen, originPostsGen) && originSession.isSameAs(getSessionKey())
        fun nextVisible(indices: List<Int>) = indices.firstNotNullOfOrNull { index ->
            postsPage.items.getOrNull(index)?.missingTitleTopicId?.takeIf { it in pending }
        }

        resolveTitlesJob = scope.launch {
            var requests = 0
            while (pending.isNotEmpty() && requests < 10 && current()) {
                visiblePosts.first { nextVisible(it) != null }
                // Recheck after scrolling settles instead of draining a stale list of rows.
                delay(titleResolveDelayMs)
                if (!current()) return@launch
                val tid = nextVisible(visiblePosts.value) ?: continue
                pending.remove(tid)
                val resolved = try {
                    getCachedTopicTitle(tid)?.takeIf { it.isNotBlank() } ?: run {
                        requests++
                        fetchTopicTitle(tid)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: CloudflareChallengeException) {
                    return@launch
                } catch (_: LoginRequiredException) {
                    return@launch
                } catch (_: ReadUnavailableException) {
                    return@launch
                } catch (_: Exception) {
                    null
                }
                if (!current()) return@launch
                if (resolved.isNullOrBlank()) continue
                _uiState.update { state ->
                    val page = state.postsPage ?: return@update state
                    if (state.postsVersion != originPostsGen) return@update state
                    state.copy(postsPage = page.copy(items = page.items.map { item ->
                        if (item.missingTitleTopicId != tid) item
                        else item.copy(targetTitle = resolved, missingTitleTopicId = null)
                    }))
                }
            }
        }
    }

    fun toggleFollow() {
        val current = _uiState.value
        val target = (current.profile?.username ?: current.activeUsername)?.trim()?.takeIf { it.isNotBlank() } ?: return
        val currentlyFollowed = current.profile?.isFollowed == true
        executeRelationMutation(
            target = target,
            kind = if (currentlyFollowed) RelationKind.UNFOLLOW else RelationKind.FOLLOW
        )
    }

    fun toggleBlock() {
        val current = _uiState.value
        val target = (current.profile?.username ?: current.activeUsername)?.trim()?.takeIf { it.isNotBlank() } ?: return
        val currentlyBlocked = current.profile?.isBlocked == true
        executeRelationMutation(
            target = target,
            kind = if (currentlyBlocked) RelationKind.UNBLOCK else RelationKind.BLOCK
        )
    }

    private fun executeRelationMutation(target: String, kind: RelationKind) {
        val originGen = pageGeneration.get()
        val originSession = getSessionKey()
        val targetKey = normalizeUsername(target)
        if (hasInFlightMutation(originSession, targetKey)) return
        if (_uiState.value.isMutatingRelation) return

        val mutationId = relationMutationSeq.incrementAndGet()
        inFlightRelations.add(
            InFlightRelation(
                id = mutationId,
                session = originSession,
                usernameKey = targetKey
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(originGen)) state.copy(isMutatingRelation = true) else state
        }

        scope.launch {
            try {
                val snackMessage = when (kind) {
                    RelationKind.UNFOLLOW -> {
                        unfollowUser(target)
                        "已取消关注 $target"
                    }
                    RelationKind.FOLLOW -> followUser(target)
                    RelationKind.UNBLOCK -> {
                        unblockUser(target)
                        "已将 $target 移出黑名单"
                    }
                    RelationKind.BLOCK -> {
                        blockUser(target)
                        "已拉黑 $target"
                    }
                }
                finishInFlight(mutationId)
                val sameSession = originSession.isSameAs(getSessionKey())
                if (sameSession) {
                    val committedAt = relationVersion.incrementAndGet()
                    when (kind) {
                        RelationKind.FOLLOW -> {
                            lastFollowOutcomes[targetKey] = RelationOutcome(originSession, committedAt, true)
                            onAddFollowedAuthor(target)
                        }
                        RelationKind.UNFOLLOW -> {
                            lastFollowOutcomes[targetKey] = RelationOutcome(originSession, committedAt, false)
                            onRemoveFollowedAuthor(target)
                        }
                        RelationKind.BLOCK -> {
                            lastBlockOutcomes[targetKey] = RelationOutcome(originSession, committedAt, true)
                            onAddBlockedAuthor(target)
                        }
                        RelationKind.UNBLOCK -> {
                            lastBlockOutcomes[targetKey] = RelationOutcome(originSession, committedAt, false)
                            onRemoveBlockedAuthor(target)
                        }
                    }
                }

                val isSamePage = isCurrentPage(originGen)
                _uiState.update { state ->
                    val stateSession = getSessionKey()
                    val sameActiveTarget = originSession.isSameAs(stateSession) &&
                        state.activeUsername?.let { normalizeUsername(it) == targetKey } == true
                    if (!isSamePage && !sameActiveTarget) {
                        return@update state
                    }
                    val updatedProfile = if (sameSession && originSession.isSameAs(stateSession)) {
                        state.profile?.let { p ->
                            val matchesTarget = normalizeUsername(p.username) == targetKey ||
                                state.activeUsername?.let { normalizeUsername(it) == targetKey } == true
                            if (!matchesTarget) p
                            else when (kind) {
                                RelationKind.FOLLOW -> p.copy(isFollowed = true)
                                RelationKind.UNFOLLOW -> p.copy(isFollowed = false)
                                RelationKind.BLOCK -> p.copy(isBlocked = true)
                                RelationKind.UNBLOCK -> p.copy(isBlocked = false)
                            }
                        }
                    } else {
                        state.profile
                    }
                    val nextMutating = hasInFlightMutation(
                        stateSession,
                        state.activeUsername?.let(::normalizeUsername)
                    )
                    state.copy(
                        isMutatingRelation = nextMutating,
                        profile = updatedProfile
                    )
                }
                if (isSamePage && sameSession && originSession.isSameAs(getSessionKey())) {
                    onSnack(snackMessage)
                }
            } catch (e: CancellationException) {
                finishInFlight(mutationId)
                updateMutatingFlagIfMatching(originGen, originSession, targetKey)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(mutationId)
                updateMutatingFlagIfMatching(originGen, originSession, targetKey)
                if (isCurrentPage(originGen) && originSession.isSameAs(getSessionKey())) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(mutationId)
                updateMutatingFlagIfMatching(originGen, originSession, targetKey)
                if (isCurrentPage(originGen) && originSession.isSameAs(getSessionKey())) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(mutationId)
                updateMutatingFlagIfMatching(originGen, originSession, targetKey)
                if (isCurrentPage(originGen) && originSession.isSameAs(getSessionKey())) {
                    onSnack(e.message ?: "操作失败")
                }
            }
        }
    }

    fun closeProfile() {
        pageGeneration.incrementAndGet()
        postsGeneration.incrementAndGet()
        profileJob?.cancel()
        postsJob?.cancel()
        resolveTitlesJob?.cancel()
        visiblePosts.value = emptyList()
        _uiState.update { UserProfileUiState() }
    }
}
