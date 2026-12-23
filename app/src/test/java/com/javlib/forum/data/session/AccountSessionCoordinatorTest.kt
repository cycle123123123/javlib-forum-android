package com.javlib.forum.data.session

import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.normalizeMirrorHost
import com.javlib.forum.ui.screens.AccountCardAction
import com.javlib.forum.ui.screens.resolveAccountCardDisplay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AccountSessionCoordinatorTest {

    private fun loggedInProfile(username: String, region: String = "CN") = UserProfile(
        loggedIn = true,
        username = username,
        region = region
    )

    private fun loggedOutProfile() = UserProfile(loggedIn = false)

    private fun unreadPm(id: String) = PrivateMessage(
        id = id,
        senderOrRecipient = "sender_$id",
        subject = "Subject $id",
        date = "2026-03-01",
        unread = true,
        url = "pm_read.php?id=$id"
    )

    private fun readPm(id: String) = unreadPm(id).copy(unread = false)

    @Test
    fun `normal loadAccountProfile updates profile, clears loading, and refreshes unread count silently`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(AppSessionState())
            val profileGate = CompletableDeferred<UserProfile>()
            val inboxGate = CompletableDeferred<List<PrivateMessage>>()
            val identitiesReported = mutableListOf<String>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { profileGate.await() },
                fetchInboxMessages = { inboxGate.await() },
                onFetchedAccountIdentityChanged = { identitiesReported.add(state.value.userProfile.username) }
            )

            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)

            profileGate.complete(loggedInProfile("alice", "JP"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("alice", state.value.userProfile.username)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals(listOf("alice"), identitiesReported)

            inboxGate.complete(listOf(unreadPm("1"), unreadPm("2"), readPm("3")))
            assertEquals(2, state.value.unreadPmCount)
            coordinator.loadAccountProfile()
            assertEquals(listOf("alice"), identitiesReported)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `out of order loadAccountProfile only lets latest request write profile, badge, and loading`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(AppSessionState())
            val profileGates = mutableListOf<CompletableDeferred<UserProfile>>()
            val inboxGates = mutableListOf<CompletableDeferred<List<PrivateMessage>>>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    CompletableDeferred<UserProfile>().also { profileGates.add(it) }.await()
                },
                fetchInboxMessages = {
                    CompletableDeferred<List<PrivateMessage>>().also { inboxGates.add(it) }.await()
                }
            )

            // Request #1 starts (slower)
            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)

            // Request #2 starts (newer)
            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)
            assertEquals(2, profileGates.size)

            // Even if #1 ignores cancellation and finishes late with a stale profile, it must be dropped
            profileGates[0].complete(loggedInProfile("stale_user"))
            assertTrue(state.value.isLoadingAccount)
            assertFalse(state.value.userProfile.loggedIn)
            assertTrue(inboxGates.isEmpty())

            // Request #2 finishes cleanly
            profileGates[1].complete(loggedInProfile("fresh_user"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("fresh_user", state.value.userProfile.username)
            assertEquals(1, inboxGates.size)

            inboxGates[0].complete(listOf(unreadPm("1")))
            assertEquals(1, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale account failure and cloudflare after newer refresh do not clear newer loading state`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(AppSessionState())
            var callIndex = 0
            val firstGate = CompletableDeferred<Unit>()
            val secondGate = CompletableDeferred<UserProfile>()
            val thirdGate = CompletableDeferred<Unit>()
            val fourthGate = CompletableDeferred<UserProfile>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    when (callIndex++) {
                        0 -> {
                            firstGate.await()
                            throw IOException("stale network error")
                        }
                        1 -> secondGate.await()
                        2 -> {
                            thirdGate.await()
                            throw CloudflareChallengeException("https://www.f101w.com/cn/myaccount.php")
                        }
                        else -> fourthGate.await()
                    }
                },
                fetchInboxMessages = { emptyList() }
            )

            // Case 1: stale IOException must not clear #2 loading
            coordinator.loadAccountProfile()
            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)
            firstGate.complete(Unit)
            assertTrue(state.value.isLoadingAccount)
            secondGate.complete(loggedInProfile("user2"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("user2", state.value.userProfile.username)

            // Case 2: stale CloudflareChallengeException must not clear #4 loading
            coordinator.loadAccountProfile()
            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)
            thirdGate.complete(Unit)
            assertTrue(state.value.isLoadingAccount)
            fourthGate.complete(loggedInProfile("user4"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("user4", state.value.userProfile.username)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `invalidateAndCancelPending drops stale account and stale unread even when coroutines complete inside NonCancellable`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    userProfile = loggedInProfile("alice"),
                    unreadPmCount = 4
                )
            )
            val oldAccountGate = CompletableDeferred<UserProfile>()
            val oldUnreadGate = CompletableDeferred<List<PrivateMessage>>()
            var accountCall = 0
            var unreadCall = 0
            val newAccountGate = CompletableDeferred<UserProfile>()
            val newUnreadGate = CompletableDeferred<List<PrivateMessage>>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    if (accountCall++ == 0) {
                        withContext(NonCancellable) { oldAccountGate.await() }
                    } else {
                        newAccountGate.await()
                    }
                },
                fetchInboxMessages = {
                    if (unreadCall++ == 0) {
                        withContext(NonCancellable) { oldUnreadGate.await() }
                    } else {
                        newUnreadGate.await()
                    }
                }
            )

            // Start old account and silent unread requests in session 0
            coordinator.loadAccountProfile()
            coordinator.refreshUnreadPmCountSilently()
            val gen0 = coordinator.currentSessionGeneration()

            // Session change: invalidate BEFORE cancel
            val gen1 = coordinator.invalidateAndCancelPending(clearUnreadBadge = true)
            assertTrue(gen1 > gen0)
            assertEquals(0, state.value.unreadPmCount)

            // Start new session refresh
            coordinator.loadAccountProfile()
            assertTrue(state.value.isLoadingAccount)

            // Old account & old unread return late (bypassing cancellation via NonCancellable)
            oldUnreadGate.complete(listOf(unreadPm("old1"), unreadPm("old2"), unreadPm("old3")))
            oldAccountGate.complete(loggedInProfile("stale_alice"))

            // Neither old unread nor old account may overwrite state or clear new loading
            assertTrue(state.value.isLoadingAccount)
            assertEquals(0, state.value.unreadPmCount)
            assertEquals("alice", state.value.userProfile.username)

            // New account & new unread succeed
            newAccountGate.complete(loggedInProfile("bob"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("bob", state.value.userProfile.username)
            newUnreadGate.complete(listOf(unreadPm("new1")))
            assertEquals(1, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `logged out account result invalidates in-flight silent unread request and keeps badge zero`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    userProfile = loggedInProfile("alice"),
                    unreadPmCount = 3
                )
            )
            val unreadGate = CompletableDeferred<List<PrivateMessage>>()
            val accountGate = CompletableDeferred<UserProfile>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { accountGate.await() },
                fetchInboxMessages = { withContext(NonCancellable) { unreadGate.await() } }
            )

            // Old silent unread request is already in-flight
            coordinator.refreshUnreadPmCountSilently()
            val genBefore = coordinator.currentSessionGeneration()

            // Account refresh comes back logged out
            coordinator.loadAccountProfile()
            accountGate.complete(loggedOutProfile())

            assertFalse(state.value.userProfile.loggedIn)
            assertFalse(state.value.isLoadingAccount)
            assertEquals(0, state.value.unreadPmCount)
            assertTrue(coordinator.currentSessionGeneration() > genBefore)

            // Delayed old unread response arrives -> MUST be ignored
            unreadGate.complete(listOf(unreadPm("1"), unreadPm("2"), unreadPm("3"), unreadPm("4")))
            assertEquals(0, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same mirror A to B to A strictly advances session generation and rejects A1 responses`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice"),
                    unreadPmCount = 2
                )
            )
            var accountCall = 0
            val a1Gate = CompletableDeferred<UserProfile>()
            val bGate = CompletableDeferred<UserProfile>()
            val a2Gate = CompletableDeferred<UserProfile>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    when (accountCall++) {
                        0 -> withContext(NonCancellable) { a1Gate.await() }
                        1 -> bGate.await()
                        else -> a2Gate.await()
                    }
                },
                fetchInboxMessages = { emptyList() }
            )

            val genA1 = coordinator.currentSessionGeneration()
            coordinator.loadAccountProfile()

            // Switch to B
            val genB = coordinator.invalidateAndCancelPending(clearUnreadBadge = true)
            coordinator.loadAccountProfile()
            bGate.complete(loggedInProfile("bob"))

            // Switch back to A on same mirror
            val genA2 = coordinator.invalidateAndCancelPending(clearUnreadBadge = true)
            coordinator.loadAccountProfile()

            assertTrue(genA1 < genB)
            assertTrue(genB < genA2)

            // Stale active unread count from A1 must be rejected even though username is A again
            coordinator.setUnreadPmCount(9, expectedSessionGen = genA1)
            assertEquals(0, state.value.unreadPmCount)

            // Stale A1 account response must not clear A2 loading
            a1Gate.complete(loggedInProfile("alice", "STALE_REGION"))
            assertTrue(state.value.isLoadingAccount)

            // Real A2 response commits
            a2Gate.complete(loggedInProfile("alice", "FRESH_REGION"))
            assertFalse(state.value.isLoadingAccount)
            assertEquals("FRESH_REGION", state.value.userProfile.region)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applyImmediateLoginProfile treats captured login HTML as new session result and rejects stale account and unread`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    userProfile = loggedOutProfile(),
                    isLoadingAccount = true,
                    unreadPmCount = 5
                )
            )
            val staleAccountGate = CompletableDeferred<UserProfile>()
            val staleUnreadGate = CompletableDeferred<List<PrivateMessage>>()
            val freshUnreadGate = CompletableDeferred<List<PrivateMessage>>()
            var unreadCall = 0

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { withContext(NonCancellable) { staleAccountGate.await() } },
                fetchInboxMessages = {
                    if (unreadCall++ == 0) {
                        withContext(NonCancellable) { staleUnreadGate.await() }
                    } else {
                        freshUnreadGate.await()
                    }
                }
            )

            // Pre-login account & unread requests in flight
            coordinator.loadAccountProfile()
            coordinator.refreshUnreadPmCountSilently()
            val oldGen = coordinator.currentSessionGeneration()

            val loginHtml = """
                <div id="userinfo">
                  <a href="logout.php">登出</a>
                  <div class="titlebox">
                    <table><tr><td>基本资料</td><td>tester01</td><td>中国</td><td>VIP</td></tr></table>
                  </div>
                </div>
            """.trimIndent()
            val mirror = "www.f101w.com"
            val accountUrl = "https://$mirror/cn/myaccount.php"
            val forumHtml = """
                <a href="logout.php">登出</a>
                <div id="rightcolumn"><table><tr><td>Forum title</td></tr></table></div>
            """.trimIndent()
            assertNull(parseCapturedAccountProfile(forumHtml, "https://$mirror/cn/publicgroups.php", mirror))
            assertNull(parseCapturedAccountProfile(loginHtml, "https://external.example.com/cn/myaccount.php", mirror))
            val immediateProfile = requireNotNull(parseCapturedAccountProfile(loginHtml, accountUrl, mirror))
            assertEquals("tester01", immediateProfile.username)

            val newGen = coordinator.applyImmediateLoginProfile(
                profile = immediateProfile,
                clearUnreadBadge = true
            )
            assertTrue(newGen > oldGen)
            assertEquals("tester01", state.value.userProfile.username)
            assertTrue(state.value.userProfile.loggedIn)
            assertFalse(state.value.isLoadingAccount)
            assertEquals(0, state.value.unreadPmCount)

            // Late responses from pre-login session must be ignored
            staleAccountGate.complete(loggedOutProfile())
            staleUnreadGate.complete(listOf(unreadPm("s1"), unreadPm("s2"), unreadPm("s3")))
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals("tester01", state.value.userProfile.username)
            assertEquals(0, state.value.unreadPmCount)

            // Silent refresh for the new session updates badge cleanly
            freshUnreadGate.complete(listOf(unreadPm("n1"), unreadPm("n2")))
            assertEquals(2, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `active setUnreadPmCount cancels older silent snapshot and rejects stale session generation`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    userProfile = loggedInProfile("alice"),
                    unreadPmCount = 3
                )
            )
            val silentGate = CompletableDeferred<List<PrivateMessage>>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { loggedInProfile("alice") },
                fetchInboxMessages = { withContext(NonCancellable) { silentGate.await() } }
            )

            val currentGen = coordinator.currentSessionGeneration()
            // Start silent background snapshot (would return 3)
            coordinator.refreshUnreadPmCountSilently()

            // Active PM action marks a message read -> sets unread to 1 in current session
            coordinator.setUnreadPmCount(1, expectedSessionGen = currentGen)
            assertEquals(1, state.value.unreadPmCount)

            // Delayed stale silent snapshot completes with 3 -> MUST NOT overwrite 1
            silentGate.complete(listOf(unreadPm("1"), unreadPm("2"), unreadPm("3")))
            assertEquals(1, state.value.unreadPmCount)

            // Cross-session active update with old generation is rejected
            val nextGen = coordinator.invalidateAndCancelPending(clearUnreadBadge = true)
            coordinator.setUnreadPmCount(7, expectedSessionGen = currentGen)
            assertEquals(0, state.value.unreadPmCount)
            coordinator.setUnreadPmCount(2, expectedSessionGen = nextGen)
            assertEquals(2, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `silent unread refresh failure never throws or clears existing badge`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    userProfile = loggedInProfile("alice"),
                    unreadPmCount = 2
                )
            )
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { loggedInProfile("alice") },
                fetchInboxMessages = { throw CloudflareChallengeException("https://www.f101w.com/cn/pm_inbox.php") }
            )

            coordinator.refreshUnreadPmCountSilently()
            assertEquals(2, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `isAccountAuthMirrorUrl distinguishes mirror auth pages from ordinary and external pages`() {
        val mirror = "www.f101w.com"
        assertTrue(isAccountAuthMirrorUrl("https://www.f101w.com/cn/myaccount.php", mirror))
        assertTrue(isAccountAuthMirrorUrl("https://www.f101w.com/tw/logout.php?confirm=1", mirror))
        assertTrue(isAccountAuthMirrorUrl("https://f101w.com/cn/login.php", mirror))
        assertTrue(isAccountAuthMirrorUrl("https://www.f101w.com/cn/register.php", mirror))

        assertFalse(isAccountAuthMirrorUrl("https://www.f101w.com/cn/vl_newrelease.php", mirror))
        assertFalse(isAccountAuthMirrorUrl("https://www.f101w.com/cn/publictopic.php?id=123", mirror))
        assertFalse(isAccountAuthMirrorUrl("https://www.f101w.com/cn/publictopic.php?ref=myaccount.php", mirror))
        assertFalse(isAccountAuthMirrorUrl("https://external.example.com/myaccount.php", mirror))
        assertFalse(isAccountAuthMirrorUrl("https://weibo.com/u/12345", mirror))
    }

    @Test
    fun `beginMirrorSwitch atomically invalidates old profile and unread badge in a single state update`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice", "CN"),
                    accountAuthState = AccountAuthState.LOGGED_IN,
                    unreadPmCount = 5
                )
            )
            val snapshots = mutableListOf<AppSessionState>()
            val collector = scope.launch {
                state.collect { snapshots.add(it) }
            }
            val gate = CompletableDeferred<UserProfile>()
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { gate.await() },
                fetchInboxMessages = { emptyList() }
            )

            // Initial snapshot is index 0
            assertEquals(1, snapshots.size)

            coordinator.beginMirrorSwitchAndLoadAccount { s ->
                s.copy(mirrorHost = "www.b61u.com", snackMessage = "已切换镜像节点：www.b61u.com")
            }

            // Must emit EXACTLY ONE observable transition — never a frame with new host + old profile/badge
            assertEquals(2, snapshots.size)
            val switched = snapshots[1]
            assertEquals("www.b61u.com", switched.mirrorHost)
            assertFalse(switched.userProfile.loggedIn)
            assertEquals(AccountAuthState.CONFIRMING, switched.accountAuthState)
            assertNull(switched.accountFailureKind)
            assertEquals(0, switched.unreadPmCount)
            assertTrue(switched.isLoadingAccount)

            val confirmingDisplay = resolveAccountCardDisplay(switched)
            assertEquals("● 正在确认", confirmingDisplay.statusText)
            assertEquals("正在确认登录状态", confirmingDisplay.title)
            assertEquals(AccountCardAction.NONE, confirmingDisplay.actionType)

            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mirror switch DNS failure transitions to unverified and distinguishes from explicit logged out`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice", "CN"),
                    accountAuthState = AccountAuthState.LOGGED_IN,
                    unreadPmCount = 3
                )
            )
            val gate = CompletableDeferred<Unit>()
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    gate.await()
                    throw IOException("页面加载失败: net::ERR_NAME_NOT_RESOLVED")
                },
                fetchInboxMessages = { emptyList() }
            )

            coordinator.beginMirrorSwitchAndLoadAccount { it.copy(mirrorHost = "www.b61u.com") }
            assertEquals(AccountAuthState.CONFIRMING, state.value.accountAuthState)
            assertFalse(state.value.userProfile.loggedIn)
            assertEquals(0, state.value.unreadPmCount)

            gate.complete(Unit)
            assertFalse(state.value.isLoadingAccount)
            assertFalse(state.value.userProfile.loggedIn)
            assertEquals(0, state.value.unreadPmCount)
            assertEquals(AccountAuthState.UNVERIFIED, state.value.accountAuthState)
            assertEquals(AccountFailureKind.DNS, state.value.accountFailureKind)

            val display = resolveAccountCardDisplay(state.value)
            assertEquals("● 暂无法确认", display.statusText)
            assertEquals("暂无法确认登录状态", display.title)
            assertEquals("域名无法解析，暂无法确认登录状态", display.subtitle)
            assertEquals("重试", display.actionLabel)
            assertEquals(AccountCardAction.RETRY, display.actionType)

            // Contrast with explicit server logged-out
            val loggedOutState = state.value.copy(
                accountAuthState = AccountAuthState.LOGGED_OUT,
                accountFailureKind = null,
                userProfile = loggedOutProfile()
            )
            val loggedOutDisplay = resolveAccountCardDisplay(loggedOutState)
            assertEquals("● 未登录", loggedOutDisplay.statusText)
            assertEquals("登录", loggedOutDisplay.actionLabel)
            assertEquals(AccountCardAction.LOGIN, loggedOutDisplay.actionType)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mirror switch CF timeout and generic errors map to distinct unverified kinds and copy`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice"),
                    accountAuthState = AccountAuthState.LOGGED_IN
                )
            )
            var nextError: Throwable? = CloudflareChallengeException("https://www.b61u.com/cn/myaccount.php")
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    val err = nextError
                    if (err != null) throw err else loggedOutProfile()
                },
                fetchInboxMessages = { emptyList() }
            )

            // Cloudflare challenge
            coordinator.beginMirrorSwitchAndLoadAccount { it.copy(mirrorHost = "www.b61u.com") }
            assertEquals(AccountAuthState.UNVERIFIED, state.value.accountAuthState)
            assertEquals(AccountFailureKind.CLOUDFLARE, state.value.accountFailureKind)
            val cfDisplay = resolveAccountCardDisplay(state.value)
            assertEquals("● 暂无法确认", cfDisplay.statusText)
            assertEquals("过盾验证", cfDisplay.actionLabel)
            assertEquals(AccountCardAction.VERIFY_CF, cfDisplay.actionType)

            // Timeout
            nextError = IOException("网络请求超时，请检查代理或节点连接")
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.UNVERIFIED, state.value.accountAuthState)
            assertEquals(AccountFailureKind.TIMEOUT, state.value.accountFailureKind)
            assertEquals("请求超时，暂无法确认登录状态", resolveAccountCardDisplay(state.value).subtitle)

            // SocketTimeoutException
            nextError = SocketTimeoutException("Read timed out")
            coordinator.loadAccountProfile()
            assertEquals(AccountFailureKind.TIMEOUT, state.value.accountFailureKind)

            // UnknownHostException
            nextError = UnknownHostException("www.b61u.com")
            coordinator.loadAccountProfile()
            assertEquals(AccountFailureKind.DNS, state.value.accountFailureKind)

            // Generic network exception
            nextError = IOException("请求失败 (HTTP 502)")
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.UNVERIFIED, state.value.accountAuthState)
            assertEquals(AccountFailureKind.NETWORK, state.value.accountFailureKind)
            assertEquals("重试", resolveAccountCardDisplay(state.value).actionLabel)

            // Explicit server logged-out clears failure kind
            nextError = null
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.LOGGED_OUT, state.value.accountAuthState)
            assertNull(state.value.accountFailureKind)
            assertFalse(state.value.userProfile.loggedIn)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mirror switch f101w to b61u DNS failure back to f101w restores account and drops stale responses`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice", "CN"),
                    accountAuthState = AccountAuthState.LOGGED_IN,
                    unreadPmCount = 2
                )
            )
            var accountCall = 0
            var unreadCall = 0
            val staleOldUnreadGate = CompletableDeferred<List<PrivateMessage>>()
            val b61uGate = CompletableDeferred<Unit>()
            val restoredAccountGate = CompletableDeferred<UserProfile>()
            val restoredUnreadGate = CompletableDeferred<List<PrivateMessage>>()
            val identityEvents = mutableListOf<String>()

            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = {
                    when (accountCall++) {
                        0 -> {
                            b61uGate.await()
                            throw IOException("页面加载失败: net::ERR_NAME_NOT_RESOLVED")
                        }
                        else -> restoredAccountGate.await()
                    }
                },
                fetchInboxMessages = {
                    when (unreadCall++) {
                        0 -> withContext(NonCancellable) { staleOldUnreadGate.await() }
                        else -> restoredUnreadGate.await()
                    }
                },
                onFetchedAccountIdentityChanged = {
                    identityEvents.add("${state.value.mirrorHost}:${state.value.userProfile.username}")
                }
            )

            // Old f101w silent unread refresh is in flight
            val genOld = coordinator.currentSessionGeneration()
            coordinator.refreshUnreadPmCountSilently()

            // Switch f101w -> b61u (DNS fails)
            val genB = coordinator.beginMirrorSwitchAndLoadAccount { it.copy(mirrorHost = "www.b61u.com") }
            assertTrue(genB > genOld)
            assertEquals(AccountAuthState.CONFIRMING, state.value.accountAuthState)
            assertEquals(0, state.value.unreadPmCount)
            assertFalse(state.value.userProfile.loggedIn)

            // Late old f101w unread response completes during b61u load -> must be dropped
            staleOldUnreadGate.complete(listOf(unreadPm("old1"), unreadPm("old2"), unreadPm("old3")))
            assertEquals(0, state.value.unreadPmCount)

            b61uGate.complete(Unit)
            assertEquals(AccountAuthState.UNVERIFIED, state.value.accountAuthState)
            assertEquals(AccountFailureKind.DNS, state.value.accountFailureKind)
            assertFalse(state.value.userProfile.loggedIn)

            // Switch back b61u -> f101w
            val genRestored = coordinator.beginMirrorSwitchAndLoadAccount { it.copy(mirrorHost = "www.f101w.com") }
            assertTrue(genRestored > genB)
            assertEquals(AccountAuthState.CONFIRMING, state.value.accountAuthState)
            assertFalse(state.value.userProfile.loggedIn)
            assertEquals(0, state.value.unreadPmCount)

            // Old gen active unread call must be dropped
            coordinator.setUnreadPmCount(9, expectedSessionGen = genOld)
            assertEquals(0, state.value.unreadPmCount)

            // Restored f101w profile succeeds without re-login
            restoredAccountGate.complete(loggedInProfile("alice", "CN"))
            assertEquals(AccountAuthState.LOGGED_IN, state.value.accountAuthState)
            assertNull(state.value.accountFailureKind)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals("alice", state.value.userProfile.username)
            assertFalse(state.value.isLoadingAccount)
            assertTrue(coordinator.currentSessionGeneration() > genRestored)
            assertEquals(listOf("www.f101w.com:alice"), identityEvents)

            // Fresh unread count for restored session updates badge
            restoredUnreadGate.complete(listOf(unreadPm("n1"), unreadPm("n2"), unreadPm("n3"), unreadPm("n4")))
            assertEquals(4, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same mirror refresh errors preserve valid logged in profile and unread badge`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.f101w.com",
                    userProfile = loggedInProfile("alice", "JP"),
                    accountAuthState = AccountAuthState.LOGGED_IN,
                    unreadPmCount = 3
                )
            )
            var currentError: Throwable = IOException("页面加载失败: net::ERR_NAME_NOT_RESOLVED")
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { throw currentError },
                fetchInboxMessages = { emptyList() }
            )

            // DNS failure on same mirror
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.LOGGED_IN, state.value.accountAuthState)
            assertNull(state.value.accountFailureKind)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals("alice", state.value.userProfile.username)
            assertEquals("JP", state.value.userProfile.region)
            assertEquals(3, state.value.unreadPmCount)
            assertFalse(state.value.isLoadingAccount)

            // CF challenge on same mirror
            currentError = CloudflareChallengeException("https://www.f101w.com/cn/myaccount.php")
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.LOGGED_IN, state.value.accountAuthState)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals(3, state.value.unreadPmCount)
            assertFalse(state.value.isLoadingAccount)

            // Timeout on same mirror
            currentError = IOException("网络请求超时，请检查代理或节点连接")
            coordinator.loadAccountProfile()
            assertEquals(AccountAuthState.LOGGED_IN, state.value.accountAuthState)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals(3, state.value.unreadPmCount)
            assertFalse(state.value.isLoadingAccount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applyImmediateLoginProfile from unverified mirror recovers directly to logged in`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val state = MutableStateFlow(
                AppSessionState(
                    mirrorHost = "www.b61u.com",
                    userProfile = loggedOutProfile(),
                    accountAuthState = AccountAuthState.UNVERIFIED,
                    accountFailureKind = AccountFailureKind.DNS,
                    unreadPmCount = 0
                )
            )
            val coordinator = AccountSessionCoordinator(
                scope = scope,
                stateFlow = state,
                fetchAccountProfile = { throw IOException("unused") },
                fetchInboxMessages = { listOf(unreadPm("1")) }
            )

            coordinator.applyImmediateLoginProfile(
                profile = loggedInProfile("alice", "CN"),
                clearUnreadBadge = true
            )
            assertEquals(AccountAuthState.LOGGED_IN, state.value.accountAuthState)
            assertNull(state.value.accountFailureKind)
            assertTrue(state.value.userProfile.loggedIn)
            assertEquals("alice", state.value.userProfile.username)
            assertFalse(state.value.isLoadingAccount)
            assertEquals(1, state.value.unreadPmCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `normalizeMirrorHost treats scheme case and trailing slash variants as identical`() {
        assertEquals("www.f101w.com", normalizeMirrorHost("www.f101w.com"))
        assertEquals("www.f101w.com", normalizeMirrorHost("  https://WWW.F101W.COM/  "))
        assertEquals("www.f101w.com", normalizeMirrorHost("HTTP://www.f101w.com///"))
        assertEquals("www.b61u.com", normalizeMirrorHost("https://www.b61u.com/"))
        assertEquals("www.f101w.com", normalizeMirrorHost("   "))
    }
}
