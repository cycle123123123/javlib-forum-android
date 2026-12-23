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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class AccountSocialUiState(
    val activeSocialPage: SocialSubPage? = null,
    val isLoadingSocial: Boolean = false,
    val isMutatingSocial: Boolean = false,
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

    private val coordinator = AccountSocialCoordinator(
        scope = viewModelScope,
        fetchFavUsers = repository::fetchFavUsers,
        removeFavUser = repository::removeFavUser,
        fetchSignaturePage = repository::fetchSignaturePage,
        saveSignature = repository::saveSignature,
        fetchBlacklistPage = repository::fetchBlacklistPage,
        addBlacklistUser = repository::addBlacklistUser,
        removeBlacklistUser = repository::removeBlacklistUser,
        fetchCommentedList = repository::fetchCommentedList,
        getSessionGeneration = appStateStore::currentSessionGeneration,
        getBlockedAuthors = { appStateStore.state.value.blockedAuthors },
        onRemoveFollowedAuthor = appStateStore::removeFollowedAuthor,
        onSetBlockedAuthors = appStateStore::setBlockedAuthors,
        onAddBlockedAuthor = appStateStore::addBlockedAuthor,
        onRemoveBlockedAuthor = appStateStore::removeBlockedAuthor,
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack
    )

    val uiState: StateFlow<AccountSocialUiState> = coordinator.uiState

    fun openSocialPage(page: SocialSubPage) = coordinator.openSocialPage(page)

    fun closeSocialPage() = coordinator.closeSocialPage()

    fun onSessionChanged(reloadActivePage: Boolean = true) =
        coordinator.onSessionChanged(reloadActivePage)

    fun loadFavUsers() = coordinator.loadFavUsers()

    fun removeFavUser(user: SocialUserItem) = coordinator.removeFavUser(user)

    fun loadSignature() = coordinator.loadSignature()

    fun saveSignature(newText: String) = coordinator.saveSignature(newText)

    fun loadBlacklist() = coordinator.loadBlacklist()

    fun addBlacklistUser(username: String) = coordinator.addBlacklistUser(username)

    fun removeBlacklistUser(user: SocialUserItem) = coordinator.removeBlacklistUser(user)

    fun loadCommentedList(page: Int = 1) = coordinator.loadCommentedList(page)
}

internal fun mergeBlacklistSnapshot(
    serverUsers: List<SocialUserItem>,
    globalAtStart: Set<String>,
    globalNow: Set<String>,
    locallyChangedKeysAfterReadStart: Set<String>
): Pair<List<SocialUserItem>, Set<String>> {
    val startKeys = globalAtStart
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toSet()
    val nowByKey = LinkedHashMap<String, String>()
    globalNow.forEach { name ->
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            nowByKey.putIfAbsent(trimmed.lowercase(Locale.ROOT), trimmed)
        }
    }
    val changedKeys = (startKeys - nowByKey.keys) +
        (nowByKey.keys - startKeys) + locallyChangedKeysAfterReadStart

    val usersByKey = LinkedHashMap<String, SocialUserItem>()
    serverUsers.forEach { item ->
        val trimmed = item.username.trim()
        if (trimmed.isNotEmpty()) {
            usersByKey.putIfAbsent(trimmed.lowercase(Locale.ROOT), item.copy(username = trimmed))
        }
    }

    changedKeys.forEach { key ->
        val display = nowByKey[key]
        if (display == null) {
            usersByKey.remove(key)
        } else if (key !in usersByKey) {
            usersByKey[key] = SocialUserItem(username = display, subtitle = "已同步黑名单")
        }
    }

    val mergedUsers = usersByKey.values.toList()
    val mergedGlobal = mergedUsers.map { it.username }.toSet()
    return mergedUsers to mergedGlobal
}

internal class AccountSocialCoordinator(
    private val scope: CoroutineScope,
    private val fetchFavUsers: suspend () -> FavUsersPage,
    private val removeFavUser: suspend (FavUsersPage, SocialUserItem) -> FavUsersPage,
    private val fetchSignaturePage: suspend () -> SignaturePage,
    private val saveSignature: suspend (SignaturePage, String) -> SignaturePage,
    private val fetchBlacklistPage: suspend () -> BlacklistPage,
    private val addBlacklistUser: suspend (BlacklistPage, String) -> BlacklistPage,
    private val removeBlacklistUser: suspend (BlacklistPage, SocialUserItem) -> BlacklistPage,
    private val fetchCommentedList: suspend (Int) -> CommentedListPage,
    private val getSessionGeneration: () -> Long = { 0L },
    private val getBlockedAuthors: () -> Set<String> = { emptySet() },
    private val onRemoveFollowedAuthor: (String) -> Unit = {},
    private val onSetBlockedAuthors: (Set<String>) -> Unit = {},
    private val onAddBlockedAuthor: (String) -> Unit = {},
    private val onRemoveBlockedAuthor: (String) -> Unit = {},
    private val onCloudflare: (String) -> Unit = {},
    private val onLoginRequired: () -> Unit = {},
    private val onSnack: (String) -> Unit = {}
) {
    private enum class WriteKind {
        REMOVE_FAV_USER,
        SAVE_SIGNATURE,
        ADD_BLACKLIST_USER,
        REMOVE_BLACKLIST_USER
    }

    private data class InFlightWrite(
        val id: Long,
        val sessionGeneration: Long,
        val page: SocialSubPage,
        val kind: WriteKind,
        val targetKey: String
    )

    private data class FavRemovalOutcome(
        val sessionGeneration: Long,
        val committedAt: Long
    )

    private data class BlacklistOutcome(
        val sessionGeneration: Long,
        val committedAt: Long
    )

    private data class SignatureOutcome(
        val sessionGeneration: Long,
        val committedAt: Long,
        val page: SignaturePage
    )

    private val _uiState = MutableStateFlow(AccountSocialUiState())
    val uiState: StateFlow<AccountSocialUiState> = _uiState.asStateFlow()

    private var activeReadJob: Job? = null
    private val pageGeneration = AtomicLong(0L)
    private val requestGeneration = AtomicLong(0L)
    private val writeSeq = AtomicLong(0L)
    private val mutationVersion = AtomicLong(0L)

    private var cachedSessionGeneration: Long? = null
    private val inFlightWrites = ArrayList<InFlightWrite>()
    private val favRemovalOutcomes = HashMap<String, FavRemovalOutcome>()
    private val blacklistOutcomes = HashMap<String, BlacklistOutcome>()
    private var lastSignatureOutcome: SignatureOutcome? = null

    private var lastFavCommitVersion: Long = 0L
    private var lastBlacklistCommitVersion: Long = 0L

    private fun normalizeKey(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)

    private fun isCurrentPage(originPageGen: Long, originSessionGen: Long): Boolean =
        pageGeneration.get() == originPageGen && getSessionGeneration() == originSessionGen

    private fun isCurrentRequest(
        originPageGen: Long,
        originRequestGen: Long,
        originSessionGen: Long
    ): Boolean =
        pageGeneration.get() == originPageGen &&
            requestGeneration.get() == originRequestGen &&
            getSessionGeneration() == originSessionGen

    private fun hasInFlightWrite(sessionGen: Long, page: SocialSubPage?): Boolean {
        if (page == null) return false
        return inFlightWrites.any { it.sessionGeneration == sessionGen && it.page == page }
    }

    private fun hasInFlightWrite(
        sessionGen: Long,
        kind: WriteKind,
        targetKey: String
    ): Boolean = inFlightWrites.any {
        it.sessionGeneration == sessionGen && it.kind == kind && it.targetKey == targetKey
    }

    private fun finishInFlight(writeId: Long) {
        inFlightWrites.removeAll { it.id == writeId }
    }

    private fun syncCacheWithSession(sessionGen: Long) {
        if (cachedSessionGeneration != sessionGen) {
            cachedSessionGeneration = sessionGen
            favRemovalOutcomes.clear()
            blacklistOutcomes.clear()
            lastSignatureOutcome = null
            lastFavCommitVersion = 0L
            lastBlacklistCommitVersion = 0L
            _uiState.update { state ->
                state.copy(
                    isLoadingSocial = false,
                    isMutatingSocial = hasInFlightWrite(sessionGen, state.activeSocialPage),
                    socialError = null,
                    favUsersPage = null,
                    signaturePage = null,
                    blacklistPage = null,
                    commentedListPage = null
                )
            }
        }
    }

    private fun cancelActiveReadInvalidating(invalidatePage: Boolean): Job? {
        if (invalidatePage) {
            pageGeneration.incrementAndGet()
        }
        requestGeneration.incrementAndGet()
        val old = activeReadJob
        activeReadJob = null
        return old
    }

    private fun updateMutatingFlagAfterWrite(
        originPageGen: Long,
        originSessionGen: Long,
        originPage: SocialSubPage
    ) {
        _uiState.update { state ->
            val currentSessionGen = getSessionGeneration()
            val samePage = isCurrentPage(originPageGen, originSessionGen)
            val sameActivePageType = currentSessionGen == originSessionGen &&
                state.activeSocialPage == originPage
            if (!samePage && !sameActivePageType) {
                return@update state
            }
            state.copy(isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage))
        }
    }

    fun openSocialPage(page: SocialSubPage) {
        val oldJob = cancelActiveReadInvalidating(invalidatePage = true)
        val sessionGen = getSessionGeneration()
        syncCacheWithSession(sessionGen)
        _uiState.update { state ->
            state.copy(
                activeSocialPage = page,
                isLoadingSocial = true,
                isMutatingSocial = hasInFlightWrite(sessionGen, page),
                socialError = null
            )
        }
        oldJob?.cancel()
        when (page) {
            SocialSubPage.FAV_USERS -> loadFavUsers()
            SocialSubPage.SIGNATURE -> loadSignature()
            SocialSubPage.BLACKLIST -> loadBlacklist()
            SocialSubPage.COMMENTED -> loadCommentedList(1)
        }
    }

    fun closeSocialPage() {
        val oldJob = cancelActiveReadInvalidating(invalidatePage = true)
        _uiState.update {
            it.copy(
                activeSocialPage = null,
                isLoadingSocial = false,
                isMutatingSocial = false,
                socialError = null
            )
        }
        oldJob?.cancel()
    }

    fun onSessionChanged(reloadActivePage: Boolean = true) {
        val activePage = _uiState.value.activeSocialPage
        val oldJob = cancelActiveReadInvalidating(invalidatePage = true)
        val sessionGen = getSessionGeneration()
        cachedSessionGeneration = sessionGen
        favRemovalOutcomes.clear()
        blacklistOutcomes.clear()
        lastSignatureOutcome = null
        lastFavCommitVersion = 0L
        lastBlacklistCommitVersion = 0L
        _uiState.update {
            it.copy(
                isLoadingSocial = false,
                isMutatingSocial = false,
                socialError = null,
                favUsersPage = null,
                signaturePage = null,
                blacklistPage = null,
                commentedListPage = null
            )
        }
        oldJob?.cancel()
        if (reloadActivePage && activePage != null) {
            openSocialPage(activePage)
        }
    }

    fun loadFavUsers() {
        if (_uiState.value.activeSocialPage != SocialSubPage.FAV_USERS) return
        val originPageGen = pageGeneration.get()
        val originSessionGen = getSessionGeneration()
        syncCacheWithSession(originSessionGen)
        val oldJob = cancelActiveReadInvalidating(invalidatePage = false)
        val originRequestGen = requestGeneration.get()
        val readStartVersion = mutationVersion.get()
        _uiState.update { state ->
            if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
            else state.copy(
                isLoadingSocial = true,
                isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                socialError = null
            )
        }
        oldJob?.cancel()
        activeReadJob = scope.launch {
            try {
                val res = fetchFavUsers()
                if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) return@launch
                activeReadJob = null
                val removedKeys = favRemovalOutcomes.entries
                    .filter { (_, outcome) ->
                        outcome.sessionGeneration == originSessionGen && outcome.committedAt > readStartVersion
                    }
                    .map { it.key }
                    .toSet()
                val resolved = if (removedKeys.isEmpty()) res else {
                    res.copy(users = res.users.filterNot { normalizeKey(it.username) in removedKeys })
                }
                _uiState.update { state ->
                    if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                    else state.copy(
                        favUsersPage = resolved,
                        isLoadingSocial = false,
                        isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                        socialError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证")
                    }
                    if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "请先登录后查看关注的坛友")
                    }
                }
            } catch (e: Exception) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = e.message ?: "加载失败")
                    }
                }
            }
        }
    }

    fun removeFavUser(user: SocialUserItem) {
        if (_uiState.value.activeSocialPage != SocialSubPage.FAV_USERS) return
        val originSessionGen = getSessionGeneration()
        if (cachedSessionGeneration != originSessionGen) return
        val current = _uiState.value.favUsersPage ?: return
        val originPageGen = pageGeneration.get()
        val originRequestGen = requestGeneration.get()
        val target = user.username.trim()
        val targetKey = normalizeKey(target)
        if (targetKey.isEmpty()) return
        if (hasInFlightWrite(originSessionGen, SocialSubPage.FAV_USERS)) return
        if (hasInFlightWrite(originSessionGen, WriteKind.REMOVE_FAV_USER, targetKey)) return

        val writeId = writeSeq.incrementAndGet()
        val writeStartFavCommitVersion = lastFavCommitVersion
        inFlightWrites.add(
            InFlightWrite(
                id = writeId,
                sessionGeneration = originSessionGen,
                page = SocialSubPage.FAV_USERS,
                kind = WriteKind.REMOVE_FAV_USER,
                targetKey = targetKey
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(originPageGen, originSessionGen)) state.copy(isMutatingSocial = true)
            else state
        }

        scope.launch {
            try {
                val updated = removeFavUser(current, user)
                finishInFlight(writeId)
                val sameSession = getSessionGeneration() == originSessionGen
                var previousFavCommitVersion = lastFavCommitVersion
                if (sameSession) {
                    val committedAt = mutationVersion.incrementAndGet()
                    previousFavCommitVersion = lastFavCommitVersion
                    lastFavCommitVersion = committedAt
                    favRemovalOutcomes[targetKey] = FavRemovalOutcome(originSessionGen, committedAt)
                    onRemoveFollowedAuthor(target)
                }

                val samePage = isCurrentPage(originPageGen, originSessionGen)
                val canReplaceFullList = samePage &&
                    requestGeneration.get() == originRequestGen &&
                    writeStartFavCommitVersion == previousFavCommitVersion &&
                    getSessionGeneration() == originSessionGen

                _uiState.update { state ->
                    val currentSessionGen = getSessionGeneration()
                    if (currentSessionGen != originSessionGen) return@update state
                    val sameActivePageType = state.activeSocialPage == SocialSubPage.FAV_USERS &&
                        cachedSessionGeneration == originSessionGen
                    if (!samePage && !sameActivePageType) return@update state

                    val nextFavPage = when {
                        canReplaceFullList -> updated
                        state.favUsersPage != null -> state.favUsersPage.copy(
                            users = state.favUsersPage.users.filterNot {
                                normalizeKey(it.username) == targetKey
                            }
                        )
                        else -> state.favUsersPage
                    }
                    state.copy(
                        favUsersPage = nextFavPage,
                        isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage)
                    )
                }
                if (samePage && getSessionGeneration() == originSessionGen) {
                    onSnack("已取消关注 ${user.username}")
                }
            } catch (e: CancellationException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.FAV_USERS)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.FAV_USERS)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.FAV_USERS)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.FAV_USERS)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onSnack("操作失败：${e.message}")
                }
            }
        }
    }

    fun loadSignature() {
        if (_uiState.value.activeSocialPage != SocialSubPage.SIGNATURE) return
        val originPageGen = pageGeneration.get()
        val originSessionGen = getSessionGeneration()
        syncCacheWithSession(originSessionGen)
        val oldJob = cancelActiveReadInvalidating(invalidatePage = false)
        val originRequestGen = requestGeneration.get()
        val readStartVersion = mutationVersion.get()
        _uiState.update { state ->
            if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
            else state.copy(
                isLoadingSocial = true,
                isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                socialError = null
            )
        }
        oldJob?.cancel()
        activeReadJob = scope.launch {
            try {
                val res = fetchSignaturePage()
                if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) return@launch
                activeReadJob = null
                val committedOutcome = lastSignatureOutcome?.takeIf {
                    it.sessionGeneration == originSessionGen && it.committedAt > readStartVersion
                }
                val resolved = committedOutcome?.page ?: res
                _uiState.update { state ->
                    if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                    else state.copy(
                        signaturePage = resolved,
                        isLoadingSocial = false,
                        isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                        socialError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证")
                    }
                    if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "请先登录后编辑个性签名")
                    }
                }
            } catch (e: Exception) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = e.message ?: "加载签名失败")
                    }
                }
            }
        }
    }

    fun saveSignature(newText: String) {
        if (_uiState.value.activeSocialPage != SocialSubPage.SIGNATURE) return
        val originSessionGen = getSessionGeneration()
        if (cachedSessionGeneration != originSessionGen) return
        val current = _uiState.value.signaturePage ?: return
        val originPageGen = pageGeneration.get()
        if (hasInFlightWrite(originSessionGen, SocialSubPage.SIGNATURE)) return

        val writeId = writeSeq.incrementAndGet()
        inFlightWrites.add(
            InFlightWrite(
                id = writeId,
                sessionGeneration = originSessionGen,
                page = SocialSubPage.SIGNATURE,
                kind = WriteKind.SAVE_SIGNATURE,
                targetKey = "signature"
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(originPageGen, originSessionGen)) state.copy(isMutatingSocial = true)
            else state
        }

        scope.launch {
            try {
                val updated = saveSignature(current, newText)
                finishInFlight(writeId)
                val sameSession = getSessionGeneration() == originSessionGen
                if (sameSession) {
                    val committedAt = mutationVersion.incrementAndGet()
                    lastSignatureOutcome = SignatureOutcome(originSessionGen, committedAt, updated)
                }

                val samePage = isCurrentPage(originPageGen, originSessionGen)
                _uiState.update { state ->
                    val currentSessionGen = getSessionGeneration()
                    if (currentSessionGen != originSessionGen) return@update state
                    val sameActivePageType = state.activeSocialPage == SocialSubPage.SIGNATURE &&
                        cachedSessionGeneration == originSessionGen
                    if (!samePage && !sameActivePageType) return@update state
                    state.copy(
                        signaturePage = updated,
                        isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage)
                    )
                }
                if (samePage && getSessionGeneration() == originSessionGen) {
                    onSnack("个性签名已保存")
                }
            } catch (e: CancellationException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.SIGNATURE)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.SIGNATURE)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.SIGNATURE)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.SIGNATURE)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onSnack("保存失败：${e.message}")
                }
            }
        }
    }

    fun loadBlacklist() {
        if (_uiState.value.activeSocialPage != SocialSubPage.BLACKLIST) return
        val originPageGen = pageGeneration.get()
        val originSessionGen = getSessionGeneration()
        syncCacheWithSession(originSessionGen)
        val oldJob = cancelActiveReadInvalidating(invalidatePage = false)
        val originRequestGen = requestGeneration.get()
        val readStartVersion = mutationVersion.get()
        val globalAtStart = getBlockedAuthors()
        _uiState.update { state ->
            if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
            else state.copy(
                isLoadingSocial = true,
                isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                socialError = null
            )
        }
        oldJob?.cancel()
        activeReadJob = scope.launch {
            try {
                val res = fetchBlacklistPage()
                if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) return@launch
                activeReadJob = null
                val changedKeysAfterStart = blacklistOutcomes
                    .filter { (_, outcome) ->
                        outcome.sessionGeneration == originSessionGen && outcome.committedAt > readStartVersion
                    }
                    .keys
                val (mergedUsers, mergedGlobal) = mergeBlacklistSnapshot(
                    serverUsers = res.users,
                    globalAtStart = globalAtStart,
                    globalNow = getBlockedAuthors(),
                    locallyChangedKeysAfterReadStart = changedKeysAfterStart
                )
                onSetBlockedAuthors(mergedGlobal)
                _uiState.update { state ->
                    if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                    else state.copy(
                        blacklistPage = res.copy(users = mergedUsers),
                        isLoadingSocial = false,
                        isMutatingSocial = hasInFlightWrite(originSessionGen, state.activeSocialPage),
                        socialError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证")
                    }
                    if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "请先登录后管理黑名单")
                    }
                }
            } catch (e: Exception) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = e.message ?: "加载黑名单失败")
                    }
                }
            }
        }
    }

    fun addBlacklistUser(username: String) {
        if (_uiState.value.activeSocialPage != SocialSubPage.BLACKLIST) return
        val originSessionGen = getSessionGeneration()
        if (cachedSessionGeneration != originSessionGen) return
        val current = _uiState.value.blacklistPage ?: return
        val originPageGen = pageGeneration.get()
        val originRequestGen = requestGeneration.get()
        val target = username.trim()
        val targetKey = normalizeKey(target)
        if (targetKey.isEmpty()) return
        if (hasInFlightWrite(originSessionGen, SocialSubPage.BLACKLIST)) return
        if (hasInFlightWrite(originSessionGen, WriteKind.ADD_BLACKLIST_USER, targetKey)) return

        val writeId = writeSeq.incrementAndGet()
        val globalAtStart = getBlockedAuthors()
        val writeStartCommitVersion = lastBlacklistCommitVersion
        inFlightWrites.add(
            InFlightWrite(
                id = writeId,
                sessionGeneration = originSessionGen,
                page = SocialSubPage.BLACKLIST,
                kind = WriteKind.ADD_BLACKLIST_USER,
                targetKey = targetKey
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(originPageGen, originSessionGen)) state.copy(isMutatingSocial = true)
            else state
        }

        scope.launch {
            try {
                val updated = addBlacklistUser(current, target)
                finishInFlight(writeId)
                val sameSession = getSessionGeneration() == originSessionGen
                var previousBlacklistCommitVersion = lastBlacklistCommitVersion
                var globalChanged = false
                if (sameSession) {
                    globalChanged = getBlockedAuthors() != globalAtStart
                    val committedAt = mutationVersion.incrementAndGet()
                    previousBlacklistCommitVersion = lastBlacklistCommitVersion
                    lastBlacklistCommitVersion = committedAt
                    blacklistOutcomes[targetKey] = BlacklistOutcome(
                        sessionGeneration = originSessionGen,
                        committedAt = committedAt
                    )
                    onAddBlockedAuthor(target)
                }

                val samePage = isCurrentPage(originPageGen, originSessionGen)
                val canReplaceFullList = samePage &&
                    requestGeneration.get() == originRequestGen &&
                    writeStartCommitVersion == previousBlacklistCommitVersion &&
                    !globalChanged &&
                    getSessionGeneration() == originSessionGen

                _uiState.update { state ->
                    val currentSessionGen = getSessionGeneration()
                    if (currentSessionGen != originSessionGen) return@update state
                    val sameActivePageType = state.activeSocialPage == SocialSubPage.BLACKLIST &&
                        cachedSessionGeneration == originSessionGen
                    if (!samePage && !sameActivePageType) return@update state

                    val nextPage = when {
                        canReplaceFullList -> updated
                        state.blacklistPage != null -> {
                            val exists = state.blacklistPage.users.any {
                                normalizeKey(it.username) == targetKey
                            }
                            if (exists) state.blacklistPage
                            else state.blacklistPage.copy(
                                users = state.blacklistPage.users + SocialUserItem(
                                    username = target,
                                    subtitle = "已同步黑名单"
                                )
                            )
                        }
                        else -> state.blacklistPage
                    }
                    state.copy(
                        blacklistPage = nextPage,
                        isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage)
                    )
                }
                if (samePage && getSessionGeneration() == originSessionGen) {
                    onSnack("已将 $target 加入黑名单")
                }
            } catch (e: CancellationException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onSnack(e.message ?: "添加失败")
                }
            }
        }
    }

    fun removeBlacklistUser(user: SocialUserItem) {
        if (_uiState.value.activeSocialPage != SocialSubPage.BLACKLIST) return
        val originSessionGen = getSessionGeneration()
        if (cachedSessionGeneration != originSessionGen) return
        val current = _uiState.value.blacklistPage ?: return
        val originPageGen = pageGeneration.get()
        val originRequestGen = requestGeneration.get()
        val target = user.username.trim()
        val targetKey = normalizeKey(target)
        if (targetKey.isEmpty()) return
        if (hasInFlightWrite(originSessionGen, SocialSubPage.BLACKLIST)) return
        if (hasInFlightWrite(originSessionGen, WriteKind.REMOVE_BLACKLIST_USER, targetKey)) return

        val writeId = writeSeq.incrementAndGet()
        val globalAtStart = getBlockedAuthors()
        val writeStartCommitVersion = lastBlacklistCommitVersion
        inFlightWrites.add(
            InFlightWrite(
                id = writeId,
                sessionGeneration = originSessionGen,
                page = SocialSubPage.BLACKLIST,
                kind = WriteKind.REMOVE_BLACKLIST_USER,
                targetKey = targetKey
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(originPageGen, originSessionGen)) state.copy(isMutatingSocial = true)
            else state
        }

        scope.launch {
            try {
                val updated = removeBlacklistUser(current, user)
                finishInFlight(writeId)
                val sameSession = getSessionGeneration() == originSessionGen
                var previousBlacklistCommitVersion = lastBlacklistCommitVersion
                var globalChanged = false
                if (sameSession) {
                    globalChanged = getBlockedAuthors() != globalAtStart
                    val committedAt = mutationVersion.incrementAndGet()
                    previousBlacklistCommitVersion = lastBlacklistCommitVersion
                    lastBlacklistCommitVersion = committedAt
                    blacklistOutcomes[targetKey] = BlacklistOutcome(
                        sessionGeneration = originSessionGen,
                        committedAt = committedAt
                    )
                    onRemoveBlockedAuthor(target)
                }

                val samePage = isCurrentPage(originPageGen, originSessionGen)
                val canReplaceFullList = samePage &&
                    requestGeneration.get() == originRequestGen &&
                    writeStartCommitVersion == previousBlacklistCommitVersion &&
                    !globalChanged &&
                    getSessionGeneration() == originSessionGen

                _uiState.update { state ->
                    val currentSessionGen = getSessionGeneration()
                    if (currentSessionGen != originSessionGen) return@update state
                    val sameActivePageType = state.activeSocialPage == SocialSubPage.BLACKLIST &&
                        cachedSessionGeneration == originSessionGen
                    if (!samePage && !sameActivePageType) return@update state

                    val nextPage = when {
                        canReplaceFullList -> updated
                        state.blacklistPage != null -> state.blacklistPage.copy(
                            users = state.blacklistPage.users.filterNot {
                                normalizeKey(it.username) == targetKey
                            }
                        )
                        else -> state.blacklistPage
                    }
                    state.copy(
                        blacklistPage = nextPage,
                        isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage)
                    )
                }
                if (samePage && getSessionGeneration() == originSessionGen) {
                    onSnack("已将 ${user.username} 移出黑名单")
                }
            } catch (e: CancellationException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(writeId)
                updateMutatingFlagAfterWrite(originPageGen, originSessionGen, SocialSubPage.BLACKLIST)
                if (isCurrentPage(originPageGen, originSessionGen)) {
                    onSnack(e.message ?: "移除失败")
                }
            }
        }
    }

    fun loadCommentedList(page: Int = 1) {
        if (_uiState.value.activeSocialPage != SocialSubPage.COMMENTED) return
        val originPageGen = pageGeneration.get()
        val originSessionGen = getSessionGeneration()
        syncCacheWithSession(originSessionGen)
        val oldJob = cancelActiveReadInvalidating(invalidatePage = false)
        val originRequestGen = requestGeneration.get()
        _uiState.update { state ->
            if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
            else state.copy(isLoadingSocial = true, isMutatingSocial = false, socialError = null)
        }
        oldJob?.cancel()
        activeReadJob = scope.launch {
            try {
                val res = fetchCommentedList(page)
                if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) return@launch
                activeReadJob = null
                _uiState.update { state ->
                    if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                    else state.copy(
                        commentedListPage = res,
                        isLoadingSocial = false,
                        isMutatingSocial = false,
                        socialError = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "需要通过 Cloudflare 验证")
                    }
                    if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                        onCloudflare(e.targetUrl)
                    }
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = "请先登录后查看讨论记录")
                    }
                }
            } catch (e: Exception) {
                if (isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) {
                    activeReadJob = null
                    _uiState.update { state ->
                        if (!isCurrentRequest(originPageGen, originRequestGen, originSessionGen)) state
                        else state.copy(isLoadingSocial = false, socialError = e.message ?: "加载讨论记录失败")
                    }
                }
            }
        }
    }
}
