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

    private data class ReadContext(
        val pageGen: Long,
        val requestGen: Long,
        val sessionGen: Long,
        val readStartVersion: Long
    )

    private data class WriteContext(
        val id: Long,
        val page: SocialSubPage,
        val kind: WriteKind,
        val targetKey: String,
        val pageGen: Long,
        val requestGen: Long,
        val sessionGen: Long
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

    private fun isCurrentRequest(ctx: ReadContext): Boolean =
        pageGeneration.get() == ctx.pageGen &&
            requestGeneration.get() == ctx.requestGen &&
            getSessionGeneration() == ctx.sessionGen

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

    private fun resetSessionCache(sessionGen: Long) {
        cachedSessionGeneration = sessionGen
        favRemovalOutcomes.clear()
        blacklistOutcomes.clear()
        lastSignatureOutcome = null
        lastFavCommitVersion = 0L
        lastBlacklistCommitVersion = 0L
    }

    private fun syncCacheWithSession(sessionGen: Long) {
        if (cachedSessionGeneration != sessionGen) {
            resetSessionCache(sessionGen)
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

    private fun <T> launchSocialRead(
        page: SocialSubPage,
        loginErrorMessage: String,
        fallbackErrorMessage: String,
        trackMutating: Boolean = true,
        fetch: suspend () -> T,
        onResult: (ReadContext, T) -> Unit
    ) {
        if (_uiState.value.activeSocialPage != page) return
        val originPageGen = pageGeneration.get()
        val originSessionGen = getSessionGeneration()
        syncCacheWithSession(originSessionGen)
        val oldJob = cancelActiveReadInvalidating(invalidatePage = false)
        val ctx = ReadContext(
            pageGen = originPageGen,
            requestGen = requestGeneration.get(),
            sessionGen = originSessionGen,
            readStartVersion = mutationVersion.get()
        )
        _uiState.update { state ->
            if (!isCurrentRequest(ctx)) state
            else state.copy(
                isLoadingSocial = true,
                isMutatingSocial = if (trackMutating) {
                    hasInFlightWrite(originSessionGen, state.activeSocialPage)
                } else {
                    false
                },
                socialError = null
            )
        }
        oldJob?.cancel()
        activeReadJob = scope.launch {
            try {
                val res = fetch()
                if (!isCurrentRequest(ctx)) return@launch
                activeReadJob = null
                onResult(ctx, res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                failSocialRead(ctx, "需要通过 Cloudflare 验证", e.targetUrl)
            } catch (e: LoginRequiredException) {
                failSocialRead(ctx, loginErrorMessage)
            } catch (e: Exception) {
                failSocialRead(ctx, e.message ?: fallbackErrorMessage)
            }
        }
    }

    private fun commitReadSuccess(
        ctx: ReadContext,
        trackMutating: Boolean = true,
        transform: (AccountSocialUiState) -> AccountSocialUiState
    ) {
        _uiState.update { state ->
            if (!isCurrentRequest(ctx)) state
            else transform(state).copy(
                isLoadingSocial = false,
                isMutatingSocial = if (trackMutating) {
                    hasInFlightWrite(ctx.sessionGen, state.activeSocialPage)
                } else {
                    false
                },
                socialError = null
            )
        }
    }

    private fun failSocialRead(
        ctx: ReadContext,
        errorMessage: String,
        cloudflareUrl: String? = null
    ) {
        if (!isCurrentRequest(ctx)) return
        activeReadJob = null
        _uiState.update { state ->
            if (!isCurrentRequest(ctx)) state
            else state.copy(isLoadingSocial = false, socialError = errorMessage)
        }
        if (cloudflareUrl != null && isCurrentRequest(ctx)) {
            onCloudflare(cloudflareUrl)
        }
    }

    private fun tryAcquireSocialWrite(
        page: SocialSubPage,
        kind: WriteKind,
        targetKey: String,
        hasTargetData: () -> Boolean,
        checkTargetLock: Boolean = true
    ): WriteContext? {
        if (_uiState.value.activeSocialPage != page) return null
        val originSessionGen = getSessionGeneration()
        if (cachedSessionGeneration != originSessionGen) return null
        if (!hasTargetData()) return null
        if (targetKey.isEmpty()) return null
        if (hasInFlightWrite(originSessionGen, page)) return null
        if (checkTargetLock && hasInFlightWrite(originSessionGen, kind, targetKey)) return null

        val ctx = WriteContext(
            id = writeSeq.incrementAndGet(),
            page = page,
            kind = kind,
            targetKey = targetKey,
            pageGen = pageGeneration.get(),
            requestGen = requestGeneration.get(),
            sessionGen = originSessionGen
        )
        inFlightWrites.add(
            InFlightWrite(
                id = ctx.id,
                sessionGeneration = ctx.sessionGen,
                page = ctx.page,
                kind = ctx.kind,
                targetKey = ctx.targetKey
            )
        )
        _uiState.update { state ->
            if (isCurrentPage(ctx.pageGen, ctx.sessionGen)) state.copy(isMutatingSocial = true)
            else state
        }
        return ctx
    }

    private fun canReplaceFullList(
        ctx: WriteContext,
        samePage: Boolean,
        writeStartCommitVersion: Long,
        previousCommitVersion: Long,
        globalChanged: Boolean = false
    ): Boolean =
        samePage &&
            requestGeneration.get() == ctx.requestGen &&
            writeStartCommitVersion == previousCommitVersion &&
            !globalChanged &&
            getSessionGeneration() == ctx.sessionGen

    private fun completeWriteState(
        ctx: WriteContext,
        successSnack: String,
        transform: (AccountSocialUiState, Boolean) -> AccountSocialUiState
    ) {
        val samePage = isCurrentPage(ctx.pageGen, ctx.sessionGen)
        _uiState.update { state ->
            val currentSessionGen = getSessionGeneration()
            if (currentSessionGen != ctx.sessionGen) return@update state
            val sameActivePageType = state.activeSocialPage == ctx.page &&
                cachedSessionGeneration == ctx.sessionGen
            if (!samePage && !sameActivePageType) return@update state
            transform(state, samePage).copy(
                isMutatingSocial = hasInFlightWrite(currentSessionGen, state.activeSocialPage)
            )
        }
        if (samePage && getSessionGeneration() == ctx.sessionGen) {
            onSnack(successSnack)
        }
    }

    private fun <T> launchSocialWrite(
        ctx: WriteContext,
        execute: suspend () -> T,
        onSuccess: (T) -> Unit,
        errorMessage: (Exception) -> String
    ) {
        scope.launch {
            try {
                val updated = execute()
                finishInFlight(ctx.id)
                onSuccess(updated)
            } catch (e: CancellationException) {
                finishInFlight(ctx.id)
                updateMutatingFlagAfterWrite(ctx.pageGen, ctx.sessionGen, ctx.page)
                throw e
            } catch (e: CloudflareChallengeException) {
                finishInFlight(ctx.id)
                updateMutatingFlagAfterWrite(ctx.pageGen, ctx.sessionGen, ctx.page)
                if (isCurrentPage(ctx.pageGen, ctx.sessionGen)) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                finishInFlight(ctx.id)
                updateMutatingFlagAfterWrite(ctx.pageGen, ctx.sessionGen, ctx.page)
                if (isCurrentPage(ctx.pageGen, ctx.sessionGen)) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                finishInFlight(ctx.id)
                updateMutatingFlagAfterWrite(ctx.pageGen, ctx.sessionGen, ctx.page)
                if (isCurrentPage(ctx.pageGen, ctx.sessionGen)) {
                    onSnack(errorMessage(e))
                }
            }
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
        resetSessionCache(getSessionGeneration())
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
        launchSocialRead(
            page = SocialSubPage.FAV_USERS,
            loginErrorMessage = "请先登录后查看关注的坛友",
            fallbackErrorMessage = "加载失败",
            fetch = fetchFavUsers,
            onResult = { ctx, res ->
                val removedKeys = favRemovalOutcomes.entries
                    .filter { (_, outcome) ->
                        outcome.sessionGeneration == ctx.sessionGen &&
                            outcome.committedAt > ctx.readStartVersion
                    }
                    .map { it.key }
                    .toSet()
                val resolved = if (removedKeys.isEmpty()) res else {
                    res.copy(users = res.users.filterNot { normalizeKey(it.username) in removedKeys })
                }
                commitReadSuccess(ctx) { state -> state.copy(favUsersPage = resolved) }
            }
        )
    }

    fun removeFavUser(user: SocialUserItem) {
        val target = user.username.trim()
        val targetKey = normalizeKey(target)
        var current: FavUsersPage? = null
        val ctx = tryAcquireSocialWrite(
            page = SocialSubPage.FAV_USERS,
            kind = WriteKind.REMOVE_FAV_USER,
            targetKey = targetKey,
            hasTargetData = {
                current = _uiState.value.favUsersPage
                current != null
            }
        ) ?: return
        val writePage = current ?: return
        val writeStartFavCommitVersion = lastFavCommitVersion

        launchSocialWrite(
            ctx = ctx,
            execute = { removeFavUser(writePage, user) },
            onSuccess = { updated ->
                var previousFavCommitVersion = lastFavCommitVersion
                if (getSessionGeneration() == ctx.sessionGen) {
                    val committedAt = mutationVersion.incrementAndGet()
                    previousFavCommitVersion = lastFavCommitVersion
                    lastFavCommitVersion = committedAt
                    favRemovalOutcomes[targetKey] = FavRemovalOutcome(ctx.sessionGen, committedAt)
                    onRemoveFollowedAuthor(target)
                }
                completeWriteState(ctx, "已取消关注 ${user.username}") { state, samePage ->
                    val replaceAll = canReplaceFullList(
                        ctx = ctx,
                        samePage = samePage,
                        writeStartCommitVersion = writeStartFavCommitVersion,
                        previousCommitVersion = previousFavCommitVersion
                    )
                    val nextFavPage = when {
                        replaceAll -> updated
                        state.favUsersPage != null -> state.favUsersPage.copy(
                            users = state.favUsersPage.users.filterNot {
                                normalizeKey(it.username) == targetKey
                            }
                        )
                        else -> state.favUsersPage
                    }
                    state.copy(favUsersPage = nextFavPage)
                }
            },
            errorMessage = { e -> "操作失败：${e.message}" }
        )
    }

    fun loadSignature() {
        launchSocialRead(
            page = SocialSubPage.SIGNATURE,
            loginErrorMessage = "请先登录后编辑个性签名",
            fallbackErrorMessage = "加载签名失败",
            fetch = fetchSignaturePage,
            onResult = { ctx, res ->
                val committedOutcome = lastSignatureOutcome?.takeIf {
                    it.sessionGeneration == ctx.sessionGen && it.committedAt > ctx.readStartVersion
                }
                val resolved = committedOutcome?.page ?: res
                commitReadSuccess(ctx) { state -> state.copy(signaturePage = resolved) }
            }
        )
    }

    fun saveSignature(newText: String) {
        var current: SignaturePage? = null
        val ctx = tryAcquireSocialWrite(
            page = SocialSubPage.SIGNATURE,
            kind = WriteKind.SAVE_SIGNATURE,
            targetKey = "signature",
            hasTargetData = {
                current = _uiState.value.signaturePage
                current != null
            },
            checkTargetLock = false
        ) ?: return
        val writePage = current ?: return

        launchSocialWrite(
            ctx = ctx,
            execute = { saveSignature(writePage, newText) },
            onSuccess = { updated ->
                if (getSessionGeneration() == ctx.sessionGen) {
                    val committedAt = mutationVersion.incrementAndGet()
                    lastSignatureOutcome = SignatureOutcome(ctx.sessionGen, committedAt, updated)
                }
                completeWriteState(ctx, "个性签名已保存") { state, _ ->
                    state.copy(signaturePage = updated)
                }
            },
            errorMessage = { e -> "保存失败：${e.message}" }
        )
    }

    fun loadBlacklist() {
        if (_uiState.value.activeSocialPage != SocialSubPage.BLACKLIST) return
        val globalAtStart = getBlockedAuthors()
        launchSocialRead(
            page = SocialSubPage.BLACKLIST,
            loginErrorMessage = "请先登录后管理黑名单",
            fallbackErrorMessage = "加载黑名单失败",
            fetch = fetchBlacklistPage,
            onResult = { ctx, res ->
                val changedKeysAfterStart = blacklistOutcomes
                    .filter { (_, outcome) ->
                        outcome.sessionGeneration == ctx.sessionGen &&
                            outcome.committedAt > ctx.readStartVersion
                    }
                    .keys
                val (mergedUsers, mergedGlobal) = mergeBlacklistSnapshot(
                    serverUsers = res.users,
                    globalAtStart = globalAtStart,
                    globalNow = getBlockedAuthors(),
                    locallyChangedKeysAfterReadStart = changedKeysAfterStart
                )
                onSetBlockedAuthors(mergedGlobal)
                commitReadSuccess(ctx) { state ->
                    state.copy(blacklistPage = res.copy(users = mergedUsers))
                }
            }
        )
    }

    private fun mutateBlacklistUser(
        rawTarget: String,
        kind: WriteKind,
        execute: suspend (BlacklistPage, String) -> BlacklistPage,
        onGlobalChange: (String) -> Unit,
        mergeFallback: (BlacklistPage, String, String) -> BlacklistPage,
        successSnack: String,
        fallbackError: String
    ) {
        val target = rawTarget.trim()
        val targetKey = normalizeKey(target)
        var current: BlacklistPage? = null
        val ctx = tryAcquireSocialWrite(
            page = SocialSubPage.BLACKLIST,
            kind = kind,
            targetKey = targetKey,
            hasTargetData = {
                current = _uiState.value.blacklistPage
                current != null
            }
        ) ?: return
        val writePage = current ?: return
        val globalAtStart = getBlockedAuthors()
        val writeStartCommitVersion = lastBlacklistCommitVersion

        launchSocialWrite(
            ctx = ctx,
            execute = { execute(writePage, target) },
            onSuccess = { updated ->
                var previousBlacklistCommitVersion = lastBlacklistCommitVersion
                var globalChanged = false
                if (getSessionGeneration() == ctx.sessionGen) {
                    globalChanged = getBlockedAuthors() != globalAtStart
                    val committedAt = mutationVersion.incrementAndGet()
                    previousBlacklistCommitVersion = lastBlacklistCommitVersion
                    lastBlacklistCommitVersion = committedAt
                    blacklistOutcomes[targetKey] = BlacklistOutcome(
                        sessionGeneration = ctx.sessionGen,
                        committedAt = committedAt
                    )
                    onGlobalChange(target)
                }
                completeWriteState(ctx, successSnack) { state, samePage ->
                    val replaceAll = canReplaceFullList(
                        ctx = ctx,
                        samePage = samePage,
                        writeStartCommitVersion = writeStartCommitVersion,
                        previousCommitVersion = previousBlacklistCommitVersion,
                        globalChanged = globalChanged
                    )
                    val nextPage = when {
                        replaceAll -> updated
                        state.blacklistPage != null -> mergeFallback(state.blacklistPage, target, targetKey)
                        else -> state.blacklistPage
                    }
                    state.copy(blacklistPage = nextPage)
                }
            },
            errorMessage = { e -> e.message ?: fallbackError }
        )
    }

    fun addBlacklistUser(username: String) {
        val target = username.trim()
        mutateBlacklistUser(
            rawTarget = target,
            kind = WriteKind.ADD_BLACKLIST_USER,
            execute = { page, name -> addBlacklistUser(page, name) },
            onGlobalChange = onAddBlockedAuthor,
            mergeFallback = { page, name, key ->
                val exists = page.users.any { normalizeKey(it.username) == key }
                if (exists) page
                else page.copy(
                    users = page.users + SocialUserItem(
                        username = name,
                        subtitle = "已同步黑名单"
                    )
                )
            },
            successSnack = "已将 $target 加入黑名单",
            fallbackError = "添加失败"
        )
    }

    fun removeBlacklistUser(user: SocialUserItem) {
        mutateBlacklistUser(
            rawTarget = user.username,
            kind = WriteKind.REMOVE_BLACKLIST_USER,
            execute = { page, _ -> removeBlacklistUser(page, user) },
            onGlobalChange = onRemoveBlockedAuthor,
            mergeFallback = { page, _, key ->
                page.copy(users = page.users.filterNot { normalizeKey(it.username) == key })
            },
            successSnack = "已将 ${user.username} 移出黑名单",
            fallbackError = "移除失败"
        )
    }

    fun loadCommentedList(page: Int = 1) {
        launchSocialRead(
            page = SocialSubPage.COMMENTED,
            loginErrorMessage = "请先登录后查看讨论记录",
            fallbackErrorMessage = "加载讨论记录失败",
            trackMutating = false,
            fetch = { fetchCommentedList(page) },
            onResult = { ctx, res ->
                commitReadSuccess(ctx, trackMutating = false) { state ->
                    state.copy(commentedListPage = res)
                }
            }
        )
    }
}
