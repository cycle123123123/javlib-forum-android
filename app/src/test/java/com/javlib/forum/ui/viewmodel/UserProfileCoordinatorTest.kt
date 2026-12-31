package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.UserPostItem
import com.javlib.forum.data.model.UserPostsPage
import com.javlib.forum.data.model.UserPublicProfile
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

class UserProfileCoordinatorTest {

    private val defaultSession = UserProfileSessionKey(
        mirrorHost = "www.f101w.com",
        languagePath = "cn",
        loggedIn = true,
        accountUsername = "me"
    )

    private fun profile(
        username: String,
        isFollowed: Boolean = false,
        isBlocked: Boolean = false
    ) = UserPublicProfile(
        username = username,
        location = "JP",
        isFollowed = isFollowed,
        isBlocked = isBlocked
    )

    private fun postsPage(
        username: String,
        page: Int = 1,
        items: List<UserPostItem> = emptyList()
    ) = UserPostsPage(
        username = username,
        items = items,
        currentPage = page,
        totalPages = 3,
        hasNextPage = page < 3
    )

    private class Harness(
        val scope: CoroutineScope,
        var session: UserProfileSessionKey = UserProfileSessionKey(
            mirrorHost = "www.f101w.com",
            languagePath = "cn",
            loggedIn = true,
            accountUsername = "me"
        ),
        var fetchProfileImpl: suspend (String) -> UserPublicProfile = { UserPublicProfile(username = it) },
        var fetchPostsImpl: suspend (String, Int) -> UserPostsPage = { u, p ->
            UserPostsPage(u, emptyList(), p, 3, p < 3)
        },
        var cachedTitleImpl: (Int) -> String? = { null },
        var fetchTitleImpl: suspend (Int) -> String? = { null },
        var followImpl: suspend (String) -> String = { "已关注坛友 $it" },
        var unfollowImpl: suspend (String) -> Unit = {},
        var blockImpl: suspend (String) -> Unit = {},
        var unblockImpl: suspend (String) -> Unit = {}
    ) {
        val followed = linkedSetOf<String>()
        val blocked = linkedSetOf<String>()
        val snacks = mutableListOf<String>()
        val cloudflareUrls = mutableListOf<String>()
        var loginPrompts = 0

        val coordinator = UserProfileCoordinator(
            scope = scope,
            fetchUserProfile = { fetchProfileImpl(it) },
            fetchUserPosts = { u, p -> fetchPostsImpl(u, p) },
            getCachedTopicTitle = { cachedTitleImpl(it) },
            fetchTopicTitle = { fetchTitleImpl(it) },
            followUser = { followImpl(it) },
            unfollowUser = { unfollowImpl(it) },
            blockUser = { blockImpl(it) },
            unblockUser = { unblockImpl(it) },
            getFollowedAuthors = { followed.toSet() },
            getBlockedAuthors = { blocked.toSet() },
            getSessionKey = { session },
            onAddFollowedAuthor = { followed.add(it) },
            onRemoveFollowedAuthor = { target -> followed.removeAll { it.equals(target, ignoreCase = true) } },
            onAddBlockedAuthor = { blocked.add(it) },
            onRemoveBlockedAuthor = { target -> blocked.removeAll { it.equals(target, ignoreCase = true) } },
            onCloudflare = { cloudflareUrls.add(it) },
            onLoginRequired = { loginPrompts++ },
            onSnack = { snacks.add(it) },
            titleResolveDelayMs = 0L
        )
    }

    @Test
    fun `follow A stale success after switching to B updates global followed but does not touch B profile, mutating, or snack`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followAGate = CompletableDeferred<String>()
            val followBGate = CompletableDeferred<String>()
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = { username ->
                    if (username == "Alice") followAGate.await() else followBGate.await()
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)

            // Switch to Bob and start a concurrent follow on Bob
            h.coordinator.openUserProfile("Bob")
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertEquals("Bob", h.coordinator.uiState.value.profile?.username)
            h.coordinator.toggleFollow()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)

            // Alice's delayed success arrives while Bob's follow is still in flight
            followAGate.complete("已关注坛友 Alice")

            assertEquals(setOf("Alice"), h.followed)
            val bobState = h.coordinator.uiState.value
            assertEquals("Bob", bobState.profile?.username)
            assertFalse(bobState.profile!!.isFollowed)
            assertTrue(bobState.isMutatingRelation)
            assertTrue(h.snacks.isEmpty())
            assertTrue(h.cloudflareUrls.isEmpty())
            assertEquals(0, h.loginPrompts)

            // Now Bob's follow finishes normally
            followBGate.complete("已关注坛友 Bob")
            assertEquals(setOf("Alice", "Bob"), h.followed)
            assertTrue(h.coordinator.uiState.value.profile!!.isFollowed)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertEquals(listOf("已关注坛友 Bob"), h.snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `follow A stale failures after switching to B do not clear B mutating state or open dialogs`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followAGate = CompletableDeferred<Unit>()
            val followBGate = CompletableDeferred<String>()
            var failureToThrow: Exception = CloudflareChallengeException("https://cf/alice")

            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = { username ->
                    if (username == "Alice") {
                        followAGate.await()
                        throw failureToThrow
                    } else {
                        followBGate.await()
                    }
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            h.coordinator.openUserProfile("Bob")
            h.coordinator.toggleFollow()

            failureToThrow = CloudflareChallengeException("https://cf/alice")
            followAGate.complete(Unit)

            assertTrue(h.followed.isEmpty())
            assertEquals("Bob", h.coordinator.uiState.value.profile?.username)
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.snacks.isEmpty())
            assertTrue(h.cloudflareUrls.isEmpty())
            assertEquals(0, h.loginPrompts)

            followBGate.complete("已关注坛友 Bob")
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unfollow A stale success after closeProfile updates global state without snack or reopening`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val unfollowGate = CompletableDeferred<Unit>()
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = true) },
                unfollowImpl = { unfollowGate.await() }
            )
            h.followed.add("Alice")

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            h.coordinator.closeProfile()
            assertNull(h.coordinator.uiState.value.activeUsername)

            unfollowGate.complete(Unit)

            assertTrue(h.followed.isEmpty())
            assertNull(h.coordinator.uiState.value.activeUsername)
            assertNull(h.coordinator.uiState.value.profile)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.snacks.isEmpty())
            assertTrue(h.cloudflareUrls.isEmpty())
            assertEquals(0, h.loginPrompts)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `concurrent block A and block B update global blocked set by target without clobbering B`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val blockAGate = CompletableDeferred<Unit>()
            val blockBGate = CompletableDeferred<Unit>()
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isBlocked = false) },
                blockImpl = { username ->
                    if (username == "Alice") blockAGate.await() else blockBGate.await()
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleBlock()

            h.coordinator.openUserProfile("Bob")
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            h.coordinator.toggleBlock()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)

            // Bob finishes first
            blockBGate.complete(Unit)
            assertEquals(setOf("Bob"), h.blocked)
            assertTrue(h.coordinator.uiState.value.profile!!.isBlocked)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertEquals(listOf("已拉黑 Bob"), h.snacks)

            // Alice finishes second -> must add Alice without removing Bob or emitting snack
            blockAGate.complete(Unit)
            assertEquals(setOf("Bob", "Alice"), h.blocked)
            assertEquals("Bob", h.coordinator.uiState.value.profile?.username)
            assertTrue(h.coordinator.uiState.value.profile!!.isBlocked)
            assertEquals(listOf("已拉黑 Bob"), h.snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mutation completing after session change does not pollute new session global state, profile, or dialogs`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followGate = CompletableDeferred<String>()
            val h = Harness(
                scope = scope,
                session = defaultSession,
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = { followGate.await() }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)

            // Switch mirror/account session and reopen Alice
            h.session = defaultSession.copy(mirrorHost = "www.b61u.com", accountUsername = "other")
            h.coordinator.openUserProfile("Alice")
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)

            followGate.complete("已关注坛友 Alice")

            assertTrue(h.followed.isEmpty())
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.snacks.isEmpty())
            assertTrue(h.cloudflareUrls.isEmpty())
            assertEquals(0, h.loginPrompts)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same username close and reopen while follow is in flight prevents duplicate request and converges UI without stale snack`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followGate = CompletableDeferred<String>()
            var followCalls = 0
            var unfollowCalls = 0
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = {
                    followCalls++
                    followGate.await()
                },
                unfollowImpl = { unfollowCalls++ }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            assertEquals(1, followCalls)

            // Close and reopen SAME username while follow is still in flight
            h.coordinator.closeProfile()
            h.coordinator.openUserProfile("Alice")
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)

            // Duplicate / opposite clicks must be ignored while original write is still in flight
            h.coordinator.toggleFollow()
            h.coordinator.toggleBlock()
            assertEquals(1, followCalls)
            assertEquals(0, unfollowCalls)

            // Original follow completes on server
            followGate.complete("已关注坛友 Alice")

            assertEquals(setOf("Alice"), h.followed)
            assertTrue(h.coordinator.uiState.value.profile!!.isFollowed)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.snacks.isEmpty()) // old page generation does not emit snack
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same username refresh with stale read finishing after unfollow commit converges to unfollowed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val unfollowGate = CompletableDeferred<Unit>()
            val refreshProfileGate = CompletableDeferred<UserPublicProfile>()
            var profileCalls = 0

            val h = Harness(
                scope = scope,
                fetchProfileImpl = { username ->
                    profileCalls++
                    if (profileCalls == 1) profile(username, isFollowed = true)
                    else refreshProfileGate.await()
                },
                unfollowImpl = { unfollowGate.await() }
            )
            h.followed.add("Alice")

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()

            // Manual refresh starts a new read while unfollow is still in flight
            h.coordinator.refreshProfile()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.coordinator.uiState.value.isLoadingProfile)

            // Unfollow commits BEFORE the refresh read returns
            unfollowGate.complete(Unit)
            assertTrue(h.followed.isEmpty())
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertTrue(h.snacks.isEmpty())

            // Stale refresh read returns pre-unfollow HTML (isFollowed = true)
            refreshProfileGate.complete(profile("Alice", isFollowed = true))

            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertFalse(h.coordinator.uiState.value.isLoadingProfile)
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same username refresh while follow fails with login required unblocks button without stale login prompt`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followGate = CompletableDeferred<Unit>()
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = {
                    followGate.await()
                    throw LoginRequiredException("https://example.com/myaccount.php")
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()
            h.coordinator.refreshProfile()
            assertTrue(h.coordinator.uiState.value.isMutatingRelation)

            followGate.complete(Unit)

            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertTrue(h.followed.isEmpty())
            assertEquals(0, h.loginPrompts)
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `current page follow, unfollow, block, and unblock succeed normally with global updates and snacks`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it, isFollowed = false, isBlocked = false) },
                followImpl = { "已关注坛友 $it" }
            )

            h.coordinator.openUserProfile("Alice")

            h.coordinator.toggleFollow()
            assertTrue(h.coordinator.uiState.value.profile!!.isFollowed)
            assertEquals(setOf("Alice"), h.followed)
            assertEquals("已关注坛友 Alice", h.snacks.last())

            h.coordinator.toggleFollow()
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertTrue(h.followed.isEmpty())
            assertEquals("已取消关注 Alice", h.snacks.last())

            h.coordinator.toggleBlock()
            assertTrue(h.coordinator.uiState.value.profile!!.isBlocked)
            assertEquals(setOf("Alice"), h.blocked)
            assertEquals("已拉黑 Alice", h.snacks.last())

            h.coordinator.toggleBlock()
            assertFalse(h.coordinator.uiState.value.profile!!.isBlocked)
            assertTrue(h.blocked.isEmpty())
            assertEquals("已将 Alice 移出黑名单", h.snacks.last())
            assertFalse(h.coordinator.uiState.value.isMutatingRelation)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale profile load and CF error after switching to B do not overwrite B or open CF dialog`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val aliceGate = CompletableDeferred<Unit>()
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { username ->
                    if (username == "Alice") {
                        withContext(NonCancellable) { aliceGate.await() }
                        throw CloudflareChallengeException("https://cf/alice-profile")
                    } else {
                        profile(username, isFollowed = true)
                    }
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.openUserProfile("Bob")

            aliceGate.complete(Unit)

            assertEquals("Bob", h.coordinator.uiState.value.profile?.username)
            assertTrue(h.coordinator.uiState.value.profile!!.isFollowed)
            assertNull(h.coordinator.uiState.value.profileError)
            assertTrue(h.cloudflareUrls.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale posts page response after switching to newer page does not overwrite page or open CF dialog`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val page1Gate = CompletableDeferred<Unit>()
            val page2Item = UserPostItem(
                id = "p2",
                targetTitle = "Page2 Item",
                targetUrl = "publictopic.php?id=200&page=1",
                excerpt = "p2",
                timestamp = "2026-01-02"
            )
            var throwCf = false
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it) },
                fetchPostsImpl = { u, page ->
                    if (page == 1) {
                        withContext(NonCancellable) { page1Gate.await() }
                        if (throwCf) throw CloudflareChallengeException("https://cf/posts-p1")
                        postsPage(u, 1, emptyList())
                    } else {
                        postsPage(u, 2, listOf(page2Item))
                    }
                }
            )

            h.coordinator.openUserProfile("Alice")
            h.coordinator.loadUserPostsPage(2)
            assertEquals(2, h.coordinator.uiState.value.postsPage!!.currentPage)

            throwCf = true
            page1Gate.complete(Unit)

            assertEquals(2, h.coordinator.uiState.value.postsPage!!.currentPage)
            assertEquals(listOf(page2Item), h.coordinator.uiState.value.postsPage!!.items)
            assertNull(h.coordinator.uiState.value.postsError)
            assertTrue(h.cloudflareUrls.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale posts page load and title backfill do not pollute newer page while active page caches and resolves titles`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val title1Gate = CompletableDeferred<String?>()
            val title2Gate = CompletableDeferred<String?>()
            var titleCalls = 0
            val item1 = UserPostItem(
                id = "p1",
                targetTitle = "主题 #777",
                missingTitleTopicId = 777,
                targetUrl = "publictopic.php?id=777&page=1",
                excerpt = "first",
                timestamp = "2026-01-01"
            )
            val cachedItem = UserPostItem(
                id = "p2",
                targetTitle = "主题 #888",
                missingTitleTopicId = 888,
                targetUrl = "publictopic.php?id=888&page=1",
                excerpt = "cached",
                timestamp = "2026-01-02"
            )
            val page2Item = UserPostItem(
                id = "p3",
                targetTitle = "主题 #777",
                missingTitleTopicId = 777,
                targetUrl = "publictopic.php?id=777&page=2",
                excerpt = "second",
                timestamp = "2026-01-03"
            )

            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it) },
                fetchPostsImpl = { u, page ->
                    if (page == 1) postsPage(u, 1, listOf(item1, cachedItem))
                    else postsPage(u, 2, listOf(page2Item))
                },
                cachedTitleImpl = { tid -> if (tid == 888) "Cached 888" else null },
                fetchTitleImpl = { tid ->
                    if (tid == 777) {
                        val call = ++titleCalls
                        val gate = if (call == 1) title1Gate else title2Gate
                        withContext(NonCancellable) { gate.await() }
                    } else {
                        null
                    }
                }
            )

            // Active page 1 applies cached title immediately
            h.coordinator.openUserProfile("Alice")
            val p1Items = h.coordinator.uiState.value.postsPage!!.items
            assertEquals("主题 #777", p1Items[0].targetTitle)
            assertEquals("Cached 888", p1Items[1].targetTitle)

            val firstVersion = h.coordinator.uiState.value.postsVersion
            h.coordinator.onVisiblePosts(firstVersion, listOf(0, 1))
            assertEquals(1, titleCalls)
            // Switch to page 2 while page 1's title backfill for tid=777 is still suspended
            h.coordinator.loadUserPostsPage(2)
            assertEquals(2, h.coordinator.uiState.value.postsPage!!.currentPage)
            assertEquals("主题 #777", h.coordinator.uiState.value.postsPage!!.items[0].targetTitle)

            h.coordinator.onVisiblePosts(firstVersion, listOf(0))
            assertEquals(1, titleCalls)
            h.coordinator.onVisiblePosts(h.coordinator.uiState.value.postsVersion, listOf(0))
            assertEquals(2, titleCalls)
            // Stale title resolution for page 1 completes -> must NOT overwrite page 2's item for tid=777
            title1Gate.complete("Stale Title 777")
            assertEquals(2, h.coordinator.uiState.value.postsPage!!.currentPage)
            assertEquals("主题 #777", h.coordinator.uiState.value.postsPage!!.items[0].targetTitle)

            // Active title resolution for page 2 completes -> updates page 2 normally
            title2Gate.complete("Fresh Title 777")
            assertEquals("Fresh Title 777", h.coordinator.uiState.value.postsPage!!.items[0].targetTitle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `active page title backfill updates matching topic items`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val titleGate = CompletableDeferred<String?>()
            val item = UserPostItem(
                id = "p1",
                targetTitle = "主题 #777",
                missingTitleTopicId = 777,
                targetUrl = "publictopic.php?id=777&page=1",
                excerpt = "first",
                timestamp = "2026-01-01"
            )
            val h = Harness(
                scope = scope,
                fetchProfileImpl = { profile(it) },
                fetchPostsImpl = { u, p -> postsPage(u, p, listOf(item)) },
                fetchTitleImpl = { tid -> if (tid == 777) titleGate.await() else null }
            )

            h.coordinator.openUserProfile("Alice")
            assertEquals("主题 #777", h.coordinator.uiState.value.postsPage!!.items[0].targetTitle)

            h.coordinator.onVisiblePosts(h.coordinator.uiState.value.postsVersion, listOf(0))
            titleGate.complete("Resolved 777")
            assertEquals("Resolved 777", h.coordinator.uiState.value.postsPage!!.items[0].targetTitle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `A to B to A sessionGeneration change rejects stale profile relation mutation`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val followGate = CompletableDeferred<String>()
            val h = Harness(
                scope = scope,
                session = defaultSession.copy(sessionGeneration = 1L),
                fetchProfileImpl = { profile(it, isFollowed = false) },
                followImpl = {
                    withContext(NonCancellable) { followGate.await() }
                }
            )

            // Open Alice in session A1 (gen=1) and start delayed follow mutation
            h.coordinator.openUserProfile("Alice")
            h.coordinator.toggleFollow()

            // Switch to B (gen=2), then back to same account Alice on same mirror (gen=3)
            h.session = defaultSession.copy(accountUsername = "bob", sessionGeneration = 2L)
            h.session = defaultSession.copy(accountUsername = "me", sessionGeneration = 3L)

            // Delayed A1 follow mutation completes -> sessionGeneration 1 != 3, must NOT leak into A2
            followGate.complete("已关注 Alice")

            assertTrue(h.followed.isEmpty())
            assertFalse(h.coordinator.uiState.value.profile!!.isFollowed)
            assertTrue(h.snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun missing(id: Int) = UserPostItem(
        id = "p$id", targetTitle = "主题 #$id", targetUrl = "publictopic.php?id=$id",
        excerpt = "post", timestamp = "", missingTitleTopicId = id
    )

    @Test
    fun `only visible missing titles are requested and duplicate topics share the result`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val calls = mutableListOf<Int>()
            val rows = listOf(
                missing(1), missing(2), missing(2).copy(id = "repeat"),
                missing(3).copy(targetTitle = "Original", missingTitleTopicId = null), missing(4)
            )
            val h = Harness(scope,
                fetchPostsImpl = { u, p -> postsPage(u, p, rows) },
                cachedTitleImpl = { if (it == 3 || it == 4) "Cached" else null },
                fetchTitleImpl = { calls.add(it); "Resolved $it" }
            )
            h.coordinator.openUserProfile("Alice")
            val version = h.coordinator.uiState.value.postsVersion
            assertTrue(calls.isEmpty())
            h.coordinator.onVisiblePosts(version, listOf(1, 2, 3, 4))
            assertEquals(listOf(2), calls)
            assertEquals(listOf("主题 #1", "Resolved 2", "Resolved 2", "Original", "Cached"),
                h.coordinator.uiState.value.postsPage!!.items.map { it.targetTitle })
            h.coordinator.onVisiblePosts(version, listOf(0, 1))
            assertEquals(listOf(2, 1), calls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `scrolling replaces queued work and late cache hits do not fetch`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<String>()
            val calls = mutableListOf<Int>()
            val h = Harness(scope,
                fetchPostsImpl = { u, p -> postsPage(u, p, (1..4).map(::missing)) },
                fetchTitleImpl = { calls.add(it); if (it == 1) gate.await() else "title" }
            )
            h.coordinator.openUserProfile("Alice")
            val version = h.coordinator.uiState.value.postsVersion
            h.coordinator.onVisiblePosts(version, listOf(0, 1))
            h.coordinator.onVisiblePosts(version, listOf(2, 3))
            h.cachedTitleImpl = { if (it == 3) "Late cache" else null }
            gate.complete("First")
            assertEquals(listOf(1, 4), calls)
            assertEquals("Late cache", h.coordinator.uiState.value.postsPage!!.items[2].targetTitle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a page never requests more than ten topics even when results are missing`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val calls = mutableListOf<Int>()
            val h = Harness(scope,
                fetchPostsImpl = { u, p -> postsPage(u, p, (1..14).map(::missing)) },
                fetchTitleImpl = { calls.add(it); null }
            )
            h.coordinator.openUserProfile("Alice")
            val version = h.coordinator.uiState.value.postsVersion
            h.coordinator.onVisiblePosts(version, listOf(13))
            h.coordinator.onVisiblePosts(version, (0..13).toList())
            assertEquals(listOf(14) + (1..9), calls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `challenge stops optional title reads without interrupting profile`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val calls = mutableListOf<Int>()
            val h = Harness(scope,
                fetchPostsImpl = { u, p -> postsPage(u, p, (1..3).map(::missing)) },
                fetchTitleImpl = { calls.add(it); throw CloudflareChallengeException("verify") }
            )
            h.coordinator.openUserProfile("Alice")
            h.coordinator.onVisiblePosts(h.coordinator.uiState.value.postsVersion, listOf(0, 1, 2))
            assertEquals(listOf(1), calls)
            assertTrue(h.cloudflareUrls.isEmpty())
            assertNull(h.coordinator.uiState.value.postsError)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun oldRelationshipCannotReachSamePageAfterSessionChange() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gate = CompletableDeferred<UserPublicProfile>()
            val h = Harness(scope, fetchProfileImpl = { gate.await() })
            h.coordinator.openUserProfile("alice")
            h.session = h.session.copy(sessionGeneration = 1)
            gate.complete(UserPublicProfile("alice", isFollowed = true))
            assertNull(h.coordinator.uiState.value.profile)
            assertFalse(h.coordinator.uiState.value.isLoadingProfile)
        } finally {
            scope.cancel()
        }
    }

}
