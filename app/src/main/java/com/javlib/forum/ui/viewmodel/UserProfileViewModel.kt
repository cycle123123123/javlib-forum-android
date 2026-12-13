package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.UserPostsPage
import com.javlib.forum.data.model.UserPublicProfile
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.ForumLinkTarget
import com.javlib.forum.data.network.ForumParser
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UserProfileUiState(
    val activeUsername: String? = null,
    val openedFromTopicId: Int? = null,
    val profile: UserPublicProfile? = null,
    val postsPage: UserPostsPage? = null,
    val isLoadingProfile: Boolean = false,
    val isLoadingPosts: Boolean = false,
    val profileError: String? = null,
    val postsError: String? = null,
    val isMutatingRelation: Boolean = false
)

class UserProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val _uiState = MutableStateFlow(UserProfileUiState())
    val uiState: StateFlow<UserProfileUiState> = _uiState.asStateFlow()

    private var profileJob: Job? = null
    private var postsJob: Job? = null
    private var resolveTitlesJob: Job? = null

    fun openUserProfile(username: String, fromTopicId: Int? = null) {
        val target = username.trim()
        if (target.isBlank()) return
        profileJob?.cancel()
        postsJob?.cancel()
        resolveTitlesJob?.cancel()

        _uiState.update {
            UserProfileUiState(
                activeUsername = target,
                openedFromTopicId = fromTopicId,
                isLoadingProfile = true,
                isLoadingPosts = true
            )
        }

        profileJob = viewModelScope.launch {
            try {
                val p = repository.fetchUserProfile(target)
                val locallyFollowed = appStateStore.state.value.followedAuthors.any {
                    it.equals(p.username, ignoreCase = true)
                }
                val locallyBlocked = appStateStore.state.value.blockedAuthors.any {
                    it.equals(p.username, ignoreCase = true)
                }
                val resolvedProfile = p.copy(
                    isFollowed = p.isFollowed || locallyFollowed,
                    isBlocked = p.isBlocked || locallyBlocked
                )
                _uiState.update {
                    it.copy(
                        profile = resolvedProfile,
                        isLoadingProfile = false,
                        profileError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update {
                    it.copy(isLoadingProfile = false, profileError = "需要通过 Cloudflare 验证")
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoadingProfile = false, profileError = e.message ?: "加载用户资料失败")
                }
            }
        }

        loadUserPostsPage(1)
    }

    fun refreshProfile() {
        val target = _uiState.value.activeUsername ?: return
        openUserProfile(target, _uiState.value.openedFromTopicId)
    }

    fun loadUserPostsPage(page: Int) {
        val target = _uiState.value.activeUsername ?: return
        postsJob?.cancel()
        resolveTitlesJob?.cancel()
        postsJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPosts = true, postsError = null) }
            try {
                val rawPosts = repository.fetchUserPosts(target, page)
                val enrichedItems = rawPosts.items.map { item ->
                    val link = ForumParser.parseForumLink(item.targetUrl)
                    val cachedTitle = (link as? ForumLinkTarget.Topic)?.let {
                        repository.getCachedTopicTitle(it.topicId)
                    }
                    if (!cachedTitle.isNullOrBlank()) item.copy(targetTitle = cachedTitle) else item
                }
                val initialPage = rawPosts.copy(items = enrichedItems)
                _uiState.update {
                    it.copy(
                        postsPage = initialPage,
                        isLoadingPosts = false,
                        postsError = null
                    )
                }
                resolveMissingTopicTitles(initialPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update {
                    it.copy(isLoadingPosts = false, postsError = "需要通过 Cloudflare 验证")
                }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoadingPosts = false, postsError = e.message ?: "加载历史发言失败")
                }
            }
        }
    }

    private fun resolveMissingTopicTitles(postsPage: UserPostsPage) {
        val uncachedTopicIds = postsPage.items.mapNotNull { item ->
            val topic = ForumParser.parseForumLink(item.targetUrl) as? ForumLinkTarget.Topic ?: return@mapNotNull null
            topic.topicId.takeIf { repository.getCachedTopicTitle(it) == null }
        }.distinct().take(10)
        if (uncachedTopicIds.isEmpty()) return

        resolveTitlesJob?.cancel()
        resolveTitlesJob = viewModelScope.launch {
            for ((idx, tid) in uncachedTopicIds.withIndex()) {
                val resolved = try {
                    repository.fetchTopicTitle(tid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!resolved.isNullOrBlank()) {
                    _uiState.update { state ->
                        val curPage = state.postsPage ?: return@update state
                        val nextItems = curPage.items.map { item ->
                            val link = ForumParser.parseForumLink(item.targetUrl)
                            if (link is ForumLinkTarget.Topic && link.topicId == tid) {
                                item.copy(targetTitle = resolved)
                            } else {
                                item
                            }
                        }
                        state.copy(postsPage = curPage.copy(items = nextItems))
                    }
                }
                if (idx < uncachedTopicIds.lastIndex) {
                    delay(120L)
                }
            }
        }
    }

    fun toggleFollow() {
        val current = _uiState.value
        val target = current.profile?.username ?: current.activeUsername ?: return
        if (current.isMutatingRelation) return
        val currentlyFollowed = current.profile?.isFollowed == true

        viewModelScope.launch {
            _uiState.update { it.copy(isMutatingRelation = true) }
            try {
                if (currentlyFollowed) {
                    repository.unfollowUser(target)
                    appStateStore.removeFollowedAuthor(target)
                    _uiState.update {
                        it.copy(
                            isMutatingRelation = false,
                            profile = it.profile?.copy(isFollowed = false)
                        )
                    }
                    appStateStore.showSnack("已取消关注 $target")
                } else {
                    val msg = repository.followUser(target)
                    appStateStore.addFollowedAuthor(target)
                    _uiState.update {
                        it.copy(
                            isMutatingRelation = false,
                            profile = it.profile?.copy(isFollowed = true)
                        )
                    }
                    appStateStore.showSnack(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.showSnack(e.message ?: "操作失败")
            }
        }
    }

    fun toggleBlock() {
        val current = _uiState.value
        val target = current.profile?.username ?: current.activeUsername ?: return
        if (current.isMutatingRelation) return
        val currentlyBlocked = current.profile?.isBlocked == true

        viewModelScope.launch {
            _uiState.update { it.copy(isMutatingRelation = true) }
            try {
                if (currentlyBlocked) {
                    val updated = repository.unblockUserByUsername(target)
                    appStateStore.setBlockedAuthors(updated.users.map { u -> u.username }.toSet())
                    _uiState.update {
                        it.copy(
                            isMutatingRelation = false,
                            profile = it.profile?.copy(isBlocked = false)
                        )
                    }
                    appStateStore.showSnack("已将 $target 移出黑名单")
                } else {
                    val updated = repository.blockUserByUsername(target)
                    appStateStore.setBlockedAuthors(updated.users.map { u -> u.username }.toSet())
                    _uiState.update {
                        it.copy(
                            isMutatingRelation = false,
                            profile = it.profile?.copy(isBlocked = true)
                        )
                    }
                    appStateStore.showSnack("已拉黑 $target")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutatingRelation = false) }
                appStateStore.showSnack(e.message ?: "操作失败")
            }
        }
    }

    fun closeProfile() {
        profileJob?.cancel()
        postsJob?.cancel()
        resolveTitlesJob?.cancel()
        _uiState.update { UserProfileUiState() }
    }
}
