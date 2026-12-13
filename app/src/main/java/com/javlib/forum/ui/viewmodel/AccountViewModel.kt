package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.BlacklistPage
import com.javlib.forum.data.model.CommentedListPage
import com.javlib.forum.data.model.FavUsersPage
import com.javlib.forum.data.model.SignaturePage
import com.javlib.forum.data.model.SocialUserItem
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccountSocialUiState(
    val activeSocialPage: SocialSubPage? = null,
    val isLoadingSocial: Boolean = false,
    val socialError: String? = null,
    val favUsersPage: FavUsersPage? = null,
    val signaturePage: SignaturePage? = null,
    val blacklistPage: BlacklistPage? = null,
    val commentedListPage: CommentedListPage? = null
)

class AccountViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val _uiState = MutableStateFlow(AccountSocialUiState())
    val uiState: StateFlow<AccountSocialUiState> = _uiState.asStateFlow()

    fun openSocialPage(page: SocialSubPage) {
        _uiState.update {
            it.copy(
                activeSocialPage = page,
                socialError = null
            )
        }
        when (page) {
            SocialSubPage.FAV_USERS -> loadFavUsers()
            SocialSubPage.SIGNATURE -> loadSignature()
            SocialSubPage.BLACKLIST -> loadBlacklist()
            SocialSubPage.COMMENTED -> loadCommentedList(1)
        }
    }

    fun closeSocialPage() {
        _uiState.update { it.copy(activeSocialPage = null, socialError = null) }
    }

    fun loadFavUsers() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true, socialError = null) }
            try {
                val res = repository.fetchFavUsers()
                _uiState.update { it.copy(favUsersPage = res, isLoadingSocial = false) }
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证") }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "请先登录后查看关注的坛友") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = e.message ?: "加载失败") }
            }
        }
    }

    fun removeFavUser(user: SocialUserItem) {
        val current = _uiState.value.favUsersPage ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true) }
            try {
                val updated = repository.removeFavUser(current, user)
                appStateStore.removeFollowedAuthor(user.username)
                _uiState.update { it.copy(favUsersPage = updated, isLoadingSocial = false) }
                appStateStore.showSnack("已取消关注 ${user.username}")
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false) }
                appStateStore.showSnack("操作失败：${e.message}")
            }
        }
    }

    fun loadSignature() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true, socialError = null) }
            try {
                val res = repository.fetchSignaturePage()
                _uiState.update { it.copy(signaturePage = res, isLoadingSocial = false) }
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证") }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "请先登录后编辑个性签名") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = e.message ?: "加载签名失败") }
            }
        }
    }

    fun saveSignature(newText: String) {
        val current = _uiState.value.signaturePage ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true) }
            try {
                val updated = repository.saveSignature(current, newText)
                _uiState.update { it.copy(signaturePage = updated, isLoadingSocial = false) }
                appStateStore.showSnack("个性签名已保存")
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false) }
                appStateStore.showSnack("保存失败：${e.message}")
            }
        }
    }

    fun loadBlacklist() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true, socialError = null) }
            try {
                val res = repository.fetchBlacklistPage()
                appStateStore.setBlockedAuthors(res.users.map { u -> u.username }.toSet())
                _uiState.update {
                    it.copy(
                        blacklistPage = res,
                        isLoadingSocial = false
                    )
                }
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证") }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "请先登录后管理黑名单") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = e.message ?: "加载黑名单失败") }
            }
        }
    }

    fun addBlacklistUser(username: String) {
        val current = _uiState.value.blacklistPage ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true) }
            try {
                val updated = repository.addBlacklistUser(current, username)
                appStateStore.setBlockedAuthors(updated.users.map { u -> u.username }.toSet())
                _uiState.update {
                    it.copy(
                        blacklistPage = updated,
                        isLoadingSocial = false
                    )
                }
                appStateStore.showSnack("已将 $username 加入黑名单")
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false) }
                appStateStore.showSnack(e.message ?: "添加失败")
            }
        }
    }

    fun removeBlacklistUser(user: SocialUserItem) {
        val current = _uiState.value.blacklistPage ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true) }
            try {
                val updated = repository.removeBlacklistUser(current, user)
                appStateStore.setBlockedAuthors(updated.users.map { u -> u.username }.toSet())
                _uiState.update {
                    it.copy(
                        blacklistPage = updated,
                        isLoadingSocial = false
                    )
                }
                appStateStore.showSnack("已将 ${user.username} 移出黑名单")
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false) }
                appStateStore.showSnack(e.message ?: "移除失败")
            }
        }
    }

    fun loadCommentedList(page: Int = 1) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSocial = true, socialError = null) }
            try {
                val res = repository.fetchCommentedList(page)
                _uiState.update { it.copy(commentedListPage = res, isLoadingSocial = false) }
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证") }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = "请先登录后查看讨论记录") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingSocial = false, socialError = e.message ?: "加载讨论记录失败") }
            }
        }
    }
}
