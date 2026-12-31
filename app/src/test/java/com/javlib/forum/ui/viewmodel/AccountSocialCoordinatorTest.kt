package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.BlacklistPage
import com.javlib.forum.data.model.CommentedItem
import com.javlib.forum.data.model.CommentedListPage
import com.javlib.forum.data.model.FavUsersPage
import com.javlib.forum.data.model.SignaturePage
import com.javlib.forum.data.model.SocialUserItem
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AccountSocialCoordinatorTest {

    private fun user(name: String) = SocialUserItem(username = name, subtitle = "sub_$name")

    private fun favPage(vararg names: String) = FavUsersPage(names.map(::user))

    private fun sigPage(text: String) = SignaturePage(
        currentSignature = text,
        formAction = "sig",
        fieldName = "signature",
        hiddenFields = emptyMap(),
        maxLength = 500
    )

    private fun blPage(vararg names: String) = BlacklistPage(names.map(::user))

    private fun commentedPage(page: Int, vararg titles: String) = CommentedListPage(
        items = titles.mapIndexed { idx, t ->
            CommentedItem(id = "c_${page}_$idx", title = t, timestamp = "2026-03-01", url = "publictopic.php?id=${page * 10 + idx}")
        },
        currentPage = page,
        totalPages = 3,
        hasNextPage = page < 3
    )

    private class Harness(
        val scope: CoroutineScope,
        var sessionGen: Long = 1L,
        var fetchFavImpl: suspend () -> FavUsersPage = { FavUsersPage(emptyList()) },
        var removeFavImpl: suspend (SocialUserItem) -> FavUsersPage? = { error("Unexpected write") },
        var fetchSigImpl: suspend () -> SignaturePage = { SignaturePage("", "sig", "signature", emptyMap()) },
        var saveSigImpl: suspend (SignaturePage, String) -> SignaturePage = { page, text ->
            page.copy(currentSignature = text)
        },
        var fetchBlImpl: suspend () -> BlacklistPage = { BlacklistPage(emptyList()) },
        var addBlImpl: suspend (String) -> BlacklistPage = { error("Unexpected write") },
        var removeBlImpl: suspend (SocialUserItem) -> BlacklistPage = { error("Unexpected write") },
        var fetchCommentedImpl: suspend (Int) -> CommentedListPage = { p ->
            CommentedListPage(emptyList(), p, 3, p < 3)
        }
    ) {
        val followed = linkedSetOf<String>()
        val blocked = linkedSetOf<String>()
        val snacks = mutableListOf<String>()
        val cloudflareUrls = mutableListOf<String>()
        var loginPrompts = 0

        val coordinator = AccountSocialCoordinator(
            scope = scope,
            fetchFavUsers = { fetchFavImpl() },
            removeFavUserRequest = { removeFavImpl(it) },
            fetchSignaturePage = { fetchSigImpl() },
            saveSignature = { page, text -> saveSigImpl(page, text) },
            fetchBlacklistPage = { fetchBlImpl() },
            addBlacklistUserRequest = { addBlImpl(it) },
            removeBlacklistUserRequest = { removeBlImpl(it) },
            fetchCommentedList = { fetchCommentedImpl(it) },
            getSessionGeneration = { sessionGen },
            getBlockedAuthors = { blocked.toSet() },
            onRemoveFollowedAuthor = { target -> followed.removeAll { it.equals(target, ignoreCase = true) } },
            onSetBlockedAuthors = { next ->
                blocked.clear()
                blocked.addAll(next)
            },
            onAddBlockedAuthor = { blocked.add(it) },
            onRemoveBlockedAuthor = { target -> blocked.removeAll { it.equals(target, ignoreCase = true) } },
            onCloudflare = { cloudflareUrls.add(it) },
            onLoginRequired = { loginPrompts++ },
            onSnack = { snacks.add(it) }
        )
    }

    @Test
    fun `cross-page stale favUsers success and failures do not affect signature page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val favGate = CompletableDeferred<Unit>()
            val sigGate = CompletableDeferred<SignaturePage>()
            var favOutcome: () -> FavUsersPage = { favPage("Alice") }

            val h = Harness(
                scope = scope,
                fetchFavImpl = {
                    withContext(NonCancellable) { favGate.await() }
                    favOutcome()
                },
                fetchSigImpl = { sigGate.await() }
            )

            // Cross-page CF failure
            favOutcome = { throw CloudflareChallengeException("https://cf/fav") }
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)

            favGate.complete(Unit)
            assertEquals(SocialSubPage.SIGNATURE, h.coordinator.uiState.value.activeSocialPage)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertNull(h.coordinator.uiState.value.socialError)
            assertNull(h.coordinator.uiState.value.favUsersPage)
            assertTrue(h.cloudflareUrls.isEmpty())
            assertEquals(0, h.loginPrompts)
            assertTrue(h.snacks.isEmpty())

            sigGate.complete(sigPage("My Sig"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals("My Sig", h.coordinator.uiState.value.signaturePage?.currentSignature)

            // Cross-page stale success after switching to COMMENTED
            val favSuccessGate = CompletableDeferred<FavUsersPage>()
            h.fetchFavImpl = { withContext(NonCancellable) { favSuccessGate.await() } }
            h.fetchCommentedImpl = { commentedPage(it, "Topic A") }
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.openSocialPage(SocialSubPage.COMMENTED)
            favSuccessGate.complete(favPage("StaleUser"))
            assertNull(h.coordinator.uiState.value.favUsersPage)
            assertEquals(SocialSubPage.COMMENTED, h.coordinator.uiState.value.activeSocialPage)
            assertEquals("Topic A", h.coordinator.uiState.value.commentedListPage?.items?.single()?.title)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `close and reopen same page ignores stale read result and login failure`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<FavUsersPage>()
            var calls = 0

            val h = Harness(
                scope = scope,
                fetchFavImpl = {
                    if (++calls == 1) {
                        withContext(NonCancellable) { gate1.await() }
                        throw LoginRequiredException("https://example.com/myaccount.php")
                    } else {
                        gate2.await()
                    }
                }
            )

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)

            gate1.complete(Unit)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertNull(h.coordinator.uiState.value.socialError)
            assertEquals(0, h.loginPrompts)

            gate2.complete(favPage("Fresh"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals(listOf("Fresh"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `commented pagination out-of-order response and CF error do not overwrite newer page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val page1Gate = CompletableDeferred<Unit>()
            var failPage1WithCf = false
            val h = Harness(
                scope = scope,
                fetchCommentedImpl = { p ->
                    if (p == 1) {
                        withContext(NonCancellable) { page1Gate.await() }
                        if (failPage1WithCf) throw CloudflareChallengeException("https://cf/commented")
                        commentedPage(1, "Old Page 1")
                    } else {
                        commentedPage(2, "Fresh Page 2")
                    }
                }
            )

            failPage1WithCf = true
            h.coordinator.openSocialPage(SocialSubPage.COMMENTED)
            h.coordinator.loadCommentedList(2)

            assertEquals(2, h.coordinator.uiState.value.commentedListPage?.currentPage)
            assertEquals("Fresh Page 2", h.coordinator.uiState.value.commentedListPage?.items?.single()?.title)
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)

            page1Gate.complete(Unit)
            assertEquals(2, h.coordinator.uiState.value.commentedListPage?.currentPage)
            assertEquals("Fresh Page 2", h.coordinator.uiState.value.commentedListPage?.items?.single()?.title)
            assertNull(h.coordinator.uiState.value.socialError)
            assertTrue(h.cloudflareUrls.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same-page double refresh only lets latest request write data and loading`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gates = mutableListOf<CompletableDeferred<SignaturePage>>()
            val h = Harness(
                scope = scope,
                fetchSigImpl = {
                    val g = CompletableDeferred<SignaturePage>()
                    gates.add(g)
                    withContext(NonCancellable) { g.await() }
                }
            )

            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            h.coordinator.loadSignature()
            assertEquals(2, gates.size)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)

            gates[0].complete(sigPage("stale"))
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertNull(h.coordinator.uiState.value.signaturePage)

            gates[1].complete(sigPage("fresh"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals("fresh", h.coordinator.uiState.value.signaturePage?.currentSignature)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight removeFavUser prevents double click and converges on close and reopen without stale snack`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val removeGate = CompletableDeferred<FavUsersPage>()
            val reopenReadGate = CompletableDeferred<FavUsersPage>()
            var removeCalls = 0
            var fetchCalls = 0

            val h = Harness(
                scope = scope,
                fetchFavImpl = {
                    if (++fetchCalls == 1) favPage("Alice", "Bob")
                    else reopenReadGate.await()
                },
                removeFavImpl = { _ ->
                    removeCalls++
                    removeGate.await()
                }
            )
            h.followed.addAll(listOf("Alice", "Bob"))

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.removeFavUser(user("Alice"))
            h.coordinator.removeFavUser(user("Alice"))
            h.coordinator.removeFavUser(user("Bob"))
            assertEquals(1, removeCalls)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            // Close and reopen FAV_USERS while removeFavUser(Alice) is still in flight
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)
            h.coordinator.removeFavUser(user("Alice"))
            assertEquals(1, removeCalls)

            // Write commits BEFORE reopened stale read returns [Alice, Bob]
            removeGate.complete(favPage("Bob"))
            assertEquals(setOf("Bob"), h.followed)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertTrue(h.snacks.isEmpty())

            // Reopened read returns pre-commit list [Alice, Bob] -> Alice must stay removed
            reopenReadGate.complete(favPage("Alice", "Bob"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals(listOf("Bob"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight removeFavUser finishing after reopened read removes only target and avoids stale full list`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val removeGate = CompletableDeferred<FavUsersPage>()
            var fetchCalls = 0
            val h = Harness(
                scope = scope,
                fetchFavImpl = {
                    if (++fetchCalls == 1) favPage("Alice", "Bob")
                    else favPage("Alice", "Bob", "Carol")
                },
                removeFavImpl = { _ -> removeGate.await() }
            )
            h.followed.addAll(listOf("Alice", "Bob", "Carol"))

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.removeFavUser(user("Alice"))

            // Close and reopen: reopened read sees Carol too
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertEquals(listOf("Alice", "Bob", "Carol"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            // Old remove returns stale list missing Carol -> must preserve Carol via delta removal
            removeGate.complete(favPage("Bob"))
            assertEquals(listOf("Bob", "Carol"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            assertEquals(setOf("Bob", "Carol"), h.followed)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight saveSignature prevents duplicate save and converges reopened page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val saveGate = CompletableDeferred<SignaturePage>()
            val reopenGate = CompletableDeferred<SignaturePage>()
            var saveCalls = 0
            var fetchCalls = 0

            val h = Harness(
                scope = scope,
                fetchSigImpl = {
                    if (++fetchCalls == 1) sigPage("v1")
                    else reopenGate.await()
                },
                saveSigImpl = { page, _ ->
                    saveCalls++
                    saveGate.await()
                }
            )

            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            h.coordinator.saveSignature("v2")
            h.coordinator.saveSignature("v3")
            assertEquals(1, saveCalls)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            saveGate.complete(sigPage("v2"))
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertEquals("v2", h.coordinator.uiState.value.signaturePage?.currentSignature)
            assertTrue(h.snacks.isEmpty())

            // Reopened stale read finishes with v1 -> must keep committed v2
            reopenGate.complete(sigPage("v1"))
            assertEquals("v2", h.coordinator.uiState.value.signaturePage?.currentSignature)
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale write failure after switching page does not affect new page or open login or CF`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val saveGate = CompletableDeferred<Unit>()
            val h = Harness(
                scope = scope,
                fetchSigImpl = { sigPage("v1") },
                saveSigImpl = { _, _ ->
                    saveGate.await()
                    throw LoginRequiredException("https://example.com/myaccount.php")
                },
                fetchBlImpl = { blPage("BadUser") }
            )

            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            h.coordinator.saveSignature("v2")
            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertEquals(listOf("BadUser"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })

            saveGate.complete(Unit)
            assertEquals(SocialSubPage.BLACKLIST, h.coordinator.uiState.value.activeSocialPage)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals(0, h.loginPrompts)
            assertTrue(h.cloudflareUrls.isEmpty())
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `blacklist refresh does not restore a user unblocked after a local block`() {
        val (users, blocked) = mergeBlacklistSnapshot(
            serverUsers = listOf(user("Alice"), user("Bob")),
            globalAtStart = setOf("Bob"),
            globalNow = setOf("Bob"),
            locallyChangedKeysAfterReadStart = setOf("alice")
        )

        assertEquals(listOf("Bob"), users.map { it.username })
        assertEquals(setOf("Bob"), blocked)
    }

    @Test
    fun `blacklist add and remove do not clobber concurrent global block changes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val addGate = CompletableDeferred<BlacklistPage>()
            val loadGate = CompletableDeferred<BlacklistPage>()
            var fetchCalls = 0
            val h = Harness(
                scope = scope,
                fetchBlImpl = {
                    if (++fetchCalls == 1) blPage("Bob")
                    else loadGate.await()
                },
                addBlImpl = { _ -> addGate.await() }
            )

            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            assertEquals(setOf("Bob"), h.blocked)

            // Start addBlacklistUser("Alice"); concurrently UserProfileViewModel blocks "Carol"
            h.coordinator.addBlacklistUser("Alice")
            h.blocked.add("Carol")

            // Stale server response misses Carol -> must preserve Carol in global state and UI
            addGate.complete(blPage("Bob", "Alice"))
            assertEquals(setOf("Bob", "Carol", "Alice"), h.blocked)
            assertEquals(listOf("Bob", "Alice"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })

            // Refresh starts while global has {Bob, Carol, Alice}; concurrently UserProfile unblocks Bob & blocks Dave
            h.coordinator.loadBlacklist()
            h.blocked.remove("Bob")
            h.blocked.add("Dave")

            loadGate.complete(blPage("Bob", "Alice"))
            assertEquals(setOf("Alice", "Dave"), h.blocked)
            assertEquals(listOf("Alice", "Dave"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `session switch A to B to A rejects stale read and write and clears cache cleanly`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val favWriteGate = CompletableDeferred<FavUsersPage>()
            val favReadGate = CompletableDeferred<FavUsersPage>()
            val newSessionReadGate = CompletableDeferred<FavUsersPage>()
            var fetchCalls = 0

            val h = Harness(
                scope = scope,
                sessionGen = 1L,
                fetchFavImpl = {
                    when (++fetchCalls) {
                        1 -> favPage("Alice", "Bob")
                        2 -> withContext(NonCancellable) { favReadGate.await() }
                        else -> newSessionReadGate.await()
                    }
                },
                removeFavImpl = { _ -> favWriteGate.await() }
            )
            h.followed.addAll(listOf("Alice", "Bob"))

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.removeFavUser(user("Alice"))
            h.coordinator.loadFavUsers()

            // Session switches A (1) -> B (2) -> A (3)
            h.sessionGen = 2L
            h.coordinator.onSessionChanged(reloadActivePage = false)
            assertNull(h.coordinator.uiState.value.favUsersPage)
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)

            h.sessionGen = 3L
            h.coordinator.onSessionChanged(reloadActivePage = true)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertNull(h.coordinator.uiState.value.favUsersPage)

            // Late read & write from session 1 complete -> must NOT pollute session 3
            favReadGate.complete(favPage("StaleSession1"))
            favWriteGate.complete(favPage("Bob"))
            assertEquals(setOf("Alice", "Bob"), h.followed)
            assertNull(h.coordinator.uiState.value.favUsersPage)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertTrue(h.snacks.isEmpty())

            // Session 3 read completes cleanly
            newSessionReadGate.complete(favPage("NewAccountUser"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals(listOf("NewAccountUser"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `normal flows across all four social pages succeed with expected snacks and errors`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(
                scope = scope,
                fetchFavImpl = { favPage("Alice", "Bob") },
                removeFavImpl = { user ->
                    assertEquals("Alice", user.username)
                    favPage("Bob")
                },
                fetchSigImpl = { sigPage("Hello") },
                fetchBlImpl = { blPage("Spammer") },
                addBlImpl = { username -> blPage("Spammer", username) },
                removeBlImpl = { user ->
                    assertEquals("Spammer", user.username)
                    blPage("Troll")
                },
                fetchCommentedImpl = { commentedPage(it, "Topic P$it") }
            )
            h.followed.addAll(listOf("Alice", "Bob"))

            // 1. FavUsers
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertEquals(listOf("Alice", "Bob"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            h.coordinator.removeFavUser(user("Alice"))
            assertEquals(listOf("Bob"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            assertEquals(setOf("Bob"), h.followed)
            assertEquals("已取消关注 Alice", h.snacks.last())

            // 2. Signature
            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            assertEquals("Hello", h.coordinator.uiState.value.signaturePage?.currentSignature)
            h.coordinator.saveSignature("Updated")
            assertEquals("Updated", h.coordinator.uiState.value.signaturePage?.currentSignature)
            assertEquals("个性签名已保存", h.snacks.last())

            // 3. Blacklist
            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            assertEquals(setOf("Spammer"), h.blocked)
            h.coordinator.addBlacklistUser("Troll")
            assertEquals(setOf("Spammer", "Troll"), h.blocked)
            assertEquals("已将 Troll 加入黑名单", h.snacks.last())
            h.coordinator.removeBlacklistUser(user("Spammer"))
            assertEquals(setOf("Troll"), h.blocked)
            assertEquals("已将 Spammer 移出黑名单", h.snacks.last())

            // 4. Commented
            h.coordinator.openSocialPage(SocialSubPage.COMMENTED)
            assertEquals(1, h.coordinator.uiState.value.commentedListPage?.currentPage)
            assertEquals("Topic P1", h.coordinator.uiState.value.commentedListPage?.items?.single()?.title)
            h.coordinator.loadCommentedList(2)
            assertEquals(2, h.coordinator.uiState.value.commentedListPage?.currentPage)
            assertEquals("Topic P2", h.coordinator.uiState.value.commentedListPage?.items?.single()?.title)

            // Callbacks captured from closed pages cannot start more work.
            val commentedState = h.coordinator.uiState.value
            h.fetchFavImpl = { error("closed page started a read") }
            h.removeFavImpl = { _ -> error("closed page started a write") }
            h.coordinator.loadFavUsers()
            h.coordinator.removeFavUser(user("Bob"))
            assertEquals(commentedState, h.coordinator.uiState.value)
            assertEquals(setOf("Bob"), h.followed)

            // Current-page LoginRequired & Cloudflare preserve original messages
            h.fetchCommentedImpl = { throw LoginRequiredException("https://example.com/myaccount.php") }
            h.coordinator.loadCommentedList(1)
            assertEquals("请先登录后查看讨论记录", h.coordinator.uiState.value.socialError)

            h.fetchFavImpl = { throw CloudflareChallengeException("https://cf/fav-now") }
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertEquals("需要通过 Cloudflare 验证", h.coordinator.uiState.value.socialError)
            assertEquals(listOf("https://cf/fav-now"), h.cloudflareUrls)

            // Current-page normal write failure emits snack
            h.fetchSigImpl = { sigPage("Hi") }
            h.saveSigImpl = { _, _ -> throw IOException("boom") }
            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            h.coordinator.saveSignature("Fail")
            assertEquals("保存失败：boom", h.snacks.last())
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cache is cleared automatically when session generation changes before onSessionChanged`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<FavUsersPage>()
            var calls = 0
            val h = Harness(
                scope = scope,
                sessionGen = 1L,
                fetchFavImpl = {
                    if (++calls == 1) favPage("OldUser")
                    else gate.await()
                }
            )

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertEquals(listOf("OldUser"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })

            // Session generation jumps without onSessionChanged having run yet
            h.sessionGen = 2L
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertNull(h.coordinator.uiState.value.favUsersPage)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)

            gate.complete(favPage("NewUser"))
            assertEquals(listOf("NewUser"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight addBlacklistUser converges on close and reopen without stale snack`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val addGate = CompletableDeferred<BlacklistPage>()
            val reopenReadGate = CompletableDeferred<BlacklistPage>()
            var addCalls = 0
            var fetchCalls = 0

            val h = Harness(
                scope = scope,
                fetchBlImpl = {
                    if (++fetchCalls == 1) blPage("Bob")
                    else reopenReadGate.await()
                },
                addBlImpl = { _ ->
                    addCalls++
                    addGate.await()
                }
            )

            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            h.coordinator.addBlacklistUser("Alice")
            h.coordinator.addBlacklistUser("Alice")
            h.coordinator.addBlacklistUser("Carol")
            assertEquals(1, addCalls)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            // Close and reopen BLACKLIST while addBlacklistUser("Alice") is in flight
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)
            h.coordinator.addBlacklistUser("Alice")
            assertEquals(1, addCalls)

            // Write commits before reopened read returns stale [Bob]
            addGate.complete(blPage("Bob", "Alice"))
            assertEquals(setOf("Bob", "Alice"), h.blocked)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertTrue(h.snacks.isEmpty())

            // Reopened stale read must preserve Alice
            reopenReadGate.complete(blPage("Bob"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertEquals(setOf("Bob", "Alice"), h.blocked)
            assertEquals(listOf("Bob", "Alice"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight removeBlacklistUser finishing after reopened read preserves server additions`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val removeGate = CompletableDeferred<BlacklistPage>()
            var fetchCalls = 0
            val h = Harness(
                scope = scope,
                fetchBlImpl = {
                    if (++fetchCalls == 1) blPage("Alice", "Bob")
                    else blPage("Alice", "Bob", "Dave")
                },
                removeBlImpl = { _ -> removeGate.await() }
            )

            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            h.coordinator.removeBlacklistUser(user("Alice"))

            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.BLACKLIST)
            assertEquals(listOf("Alice", "Bob", "Dave"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            // Stale write response misses Dave -> delta removal keeps Dave
            removeGate.complete(blPage("Bob"))
            assertEquals(listOf("Bob", "Dave"), h.coordinator.uiState.value.blacklistPage?.users?.map { it.username })
            assertEquals(setOf("Bob", "Dave"), h.blocked)
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancelled or failed write releases lock and clears mutating flag on reopened page`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val cancelGate = CompletableDeferred<FavUsersPage>()
            var removeAttempt = 0
            val h = Harness(
                scope = scope,
                fetchFavImpl = { favPage("Alice", "Bob") },
                removeFavImpl = { user ->
                    assertEquals("Alice", user.username)
                    when (++removeAttempt) {
                        1 -> cancelGate.await()
                        2 -> throw IOException("network down")
                        else -> favPage("Bob")
                    }
                }
            )
            h.followed.addAll(listOf("Alice", "Bob"))

            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.removeFavUser(user("Alice"))
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            // Close and reopen same page; first write is cancelled -> lock must clear with no snack
            h.coordinator.closeSocialPage()
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)
            cancelGate.cancel()
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertTrue(h.snacks.isEmpty())

            // Second attempt fails normally -> shows snack and unlocks
            h.coordinator.removeFavUser(user("Alice"))
            assertEquals("操作失败：network down", h.snacks.last())
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)

            // Third attempt succeeds
            h.coordinator.removeFavUser(user("Alice"))
            assertEquals(listOf("Bob"), h.coordinator.uiState.value.favUsersPage?.users?.map { it.username })
            assertEquals("已取消关注 Alice", h.snacks.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `refresh during in-flight write keeps mutating flag until write finishes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val saveGate = CompletableDeferred<SignaturePage>()
            val readGate = CompletableDeferred<SignaturePage>()
            var fetchCalls = 0
            val h = Harness(
                scope = scope,
                fetchSigImpl = {
                    if (++fetchCalls == 1) sigPage("v1")
                    else readGate.await()
                },
                saveSigImpl = { _, _ -> saveGate.await() }
            )

            h.coordinator.openSocialPage(SocialSubPage.SIGNATURE)
            h.coordinator.saveSignature("v2")
            h.coordinator.loadSignature()
            assertTrue(h.coordinator.uiState.value.isLoadingSocial)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            readGate.complete(sigPage("v1"))
            assertFalse(h.coordinator.uiState.value.isLoadingSocial)
            assertTrue(h.coordinator.uiState.value.isMutatingSocial)

            saveGate.complete(sigPage("v2"))
            assertFalse(h.coordinator.uiState.value.isMutatingSocial)
            assertEquals("v2", h.coordinator.uiState.value.signaturePage?.currentSignature)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun confirmedRemovalDoesNotDependOnFollowUpRead() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var reads = 0
            val h = Harness(
                scope = scope,
                fetchFavImpl = { check(++reads == 1); favPage("Alice", "Bob") },
                removeFavImpl = { null }
            )
            h.coordinator.openSocialPage(SocialSubPage.FAV_USERS)
            h.coordinator.removeFavUser(user("Alice"))
            assertEquals(listOf("Bob"), h.coordinator.uiState.value.favUsersPage!!.users.map { it.username })
            assertEquals(1, reads)
        } finally {
            scope.cancel()
        }
    }

}
