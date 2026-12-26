package com.javlib.forum.data.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class AppUpdateCoordinatorTest {

    private class FakePreferences(
        override var autoCheckUpdate: Boolean = true,
        override var rootSilentInstall: Boolean = true,
        override var autoSilentUpdate: Boolean = false,
        private val defaultRepo: String = "owner/default-repo"
    ) : AppUpdatePreferences {
        override var githubRepoOverride: String = ""
            set(value) {
                field = value.trim().removePrefix("https://github.com/").trim('/')
            }

        override val effectiveGithubRepo: String
            get() = githubRepoOverride.ifBlank { defaultRepo }
    }

    private fun release(version: String = "1.2.0", sizeBytes: Long = 1024L) = ReleaseInfo(
        tagName = "v$version",
        versionName = version,
        releaseNotes = "Notes for $version",
        apkUrl = "https://example.com/app-$version.apk",
        apkName = "app-$version.apk",
        apkSizeBytes = sizeBytes,
        htmlUrl = "https://example.com/release/$version"
    )

    private fun withTempFile(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("update_coord_test_").toFile()
        try {
            block(File(dir, "javlib-forum-update.apk"))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun newCoordinator(
        scope: CoroutineScope,
        destFile: File,
        prefs: FakePreferences = FakePreferences(),
        messages: MutableList<String> = mutableListOf(),
        currentVersionName: String = "1.1.0",
        fetchLatestRelease: suspend (String) -> ReleaseInfo? = { null },
        downloadApk: suspend (String, File, (Long, Long) -> Unit) -> File = { _, f, _ ->
            f.apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        },
        verifyApk: suspend (File) -> ApkVerificationResult = { ApkVerificationResult(true) },
        installWithRoot: suspend (File) -> RootInstallResult = { RootInstallResult(true, "Success") },
        installWithSystemInstaller: (File) -> Unit = {}
    ) = AppUpdateCoordinator(
        preferences = prefs,
        currentVersionName = currentVersionName,
        apkDestFile = destFile,
        showMessage = { messages += it },
        fetchLatestRelease = fetchLatestRelease,
        downloadApk = downloadApk,
        verifyApk = verifyApk,
        installWithRoot = installWithRoot,
        installWithSystemInstaller = installWithSystemInstaller,
        scope = scope
    )

    @Test
    fun `repository change ignores previous check result`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val oldResult = CompletableDeferred<ReleaseInfo>()
            val nextRelease = release("1.3.0")
            val coordinator = newCoordinator(scope, dest, fetchLatestRelease = { repo ->
                if (repo == "owner/next") nextRelease
                else kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { oldResult.await() }
            })
            coordinator.checkForUpdates(manual = true)
            assertTrue(coordinator.state.value.isChecking)
            coordinator.updateGithubRepo("owner/next")
            coordinator.checkForUpdates(manual = true)
            oldResult.complete(release())
            assertEquals("owner/next", coordinator.state.value.githubRepo)
            assertEquals(nextRelease, coordinator.state.value.availableRelease)
            assertFalse(coordinator.state.value.isChecking)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `manual check failure shows snackbar while auto check failure stays silent`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val messages = mutableListOf<String>()
            val coordinator = newCoordinator(
                scope = scope,
                destFile = dest,
                messages = messages,
                fetchLatestRelease = { throw IOException("network down") }
            )

            coordinator.checkForUpdates(manual = false)
            assertFalse(coordinator.state.value.isChecking)
            assertTrue(messages.isEmpty())

            coordinator.checkForUpdates(manual = true)
            assertFalse(coordinator.state.value.isChecking)
            assertEquals(listOf("network down"), messages)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `null release and non-newer release clear availableRelease and notify only when manual`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val messages = mutableListOf<String>()
            var nextRelease: ReleaseInfo? = release("1.2.0")
            val coordinator = newCoordinator(
                scope = scope,
                destFile = dest,
                messages = messages,
                currentVersionName = "1.1.0",
                fetchLatestRelease = { nextRelease }
            )

            coordinator.checkForUpdates(manual = true)
            assertEquals("1.2.0", coordinator.state.value.availableRelease?.versionName)
            assertTrue(coordinator.state.value.showDialog)

            nextRelease = null
            coordinator.checkForUpdates(manual = false)
            assertNull(coordinator.state.value.availableRelease)
            assertFalse(coordinator.state.value.showDialog)
            assertTrue(messages.isEmpty())

            coordinator.checkForUpdates(manual = true)
            assertEquals(listOf("仓库暂未发布任何 Release 版本"), messages)

            messages.clear()
            nextRelease = release("1.1.0")
            coordinator.checkForUpdates(manual = true)
            assertNull(coordinator.state.value.availableRelease)
            assertFalse(coordinator.state.value.showDialog)
            assertEquals(listOf("当前已是最新版本 v1.1.0"), messages)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `silent auto update only runs when automatic check, autoSilentUpdate, and rootSilentInstall are all enabled`() =
        withTempFile { dest ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                // Case 1: manual = true with both flags enabled -> shows dialog, no download
                var downloads = 0
                var rootInstalls = 0
                val prefs1 = FakePreferences(autoSilentUpdate = true, rootSilentInstall = true)
                val c1 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = prefs1,
                    fetchLatestRelease = { release("1.2.0") },
                    downloadApk = { _, f, _ ->
                        downloads++
                        f.apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
                    },
                    installWithRoot = {
                        rootInstalls++
                        RootInstallResult(true, "Success")
                    }
                )
                c1.checkForUpdates(manual = true)
                assertTrue(c1.state.value.showDialog)
                assertEquals(0, downloads)

                // Case 2: autoSilentUpdate = true, rootSilentInstall = false -> shows dialog, no download
                val prefs2 = FakePreferences(autoSilentUpdate = true, rootSilentInstall = false)
                val c2 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = prefs2,
                    fetchLatestRelease = { release("1.2.0") },
                    downloadApk = { _, f, _ ->
                        downloads++
                        f
                    }
                )
                c2.checkForUpdates(manual = false)
                assertTrue(c2.state.value.showDialog)
                assertEquals(0, downloads)

                // Case 3: autoSilentUpdate = false, rootSilentInstall = true -> shows dialog, no download
                val prefs3 = FakePreferences(autoSilentUpdate = false, rootSilentInstall = true)
                val c3 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = prefs3,
                    fetchLatestRelease = { release("1.2.0") },
                    downloadApk = { _, f, _ ->
                        downloads++
                        f
                    }
                )
                c3.checkForUpdates(manual = false)
                assertTrue(c3.state.value.showDialog)
                assertEquals(0, downloads)

                // Case 4: manual = false, autoSilentUpdate = true, rootSilentInstall = true -> silent download + root install
                val messages = mutableListOf<String>()
                val prefs4 = FakePreferences(autoSilentUpdate = true, rootSilentInstall = true)
                val c4 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = prefs4,
                    messages = messages,
                    fetchLatestRelease = { release("1.2.0") },
                    downloadApk = { _, f, _ ->
                        downloads++
                        f.apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
                    },
                    installWithRoot = {
                        rootInstalls++
                        RootInstallResult(true, "Success")
                    }
                )
                c4.checkForUpdates(manual = false)
                assertFalse(c4.state.value.showDialog)
                assertFalse(c4.state.value.isDownloading)
                assertFalse(c4.state.value.isInstalling)
                assertEquals(1, downloads)
                assertEquals(1, rootInstalls)
                assertEquals(listOf("Root 静默安装成功，正在重启..."), messages)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `checkForUpdatesOnStartup executes at most once and respects initial autoCheckUpdate flag`() =
        withTempFile { dest ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                var fetchCount = 0
                val c1 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = FakePreferences(autoCheckUpdate = true),
                    fetchLatestRelease = {
                        fetchCount++
                        release("1.2.0")
                    }
                )
                c1.checkForUpdatesOnStartup()
                c1.checkForUpdatesOnStartup()
                assertEquals(1, fetchCount)

                var fetchCountDisabled = 0
                val c2 = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = FakePreferences(autoCheckUpdate = false),
                    fetchLatestRelease = {
                        fetchCountDisabled++
                        release("1.2.0")
                    }
                )
                c2.checkForUpdatesOnStartup()
                c2.toggleAutoCheckUpdate(true)
                c2.checkForUpdatesOnStartup()
                assertEquals(0, fetchCountDisabled)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `verification failure deletes apk, records error, and never invokes installers`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val messages = mutableListOf<String>()
            var rootCalled = false
            var sysCalled = false
            val coordinator = newCoordinator(
                scope = scope,
                destFile = dest,
                messages = messages,
                fetchLatestRelease = { release("1.2.0") },
                verifyApk = { ApkVerificationResult(false, "签名不一致") },
                installWithRoot = {
                    rootCalled = true
                    RootInstallResult(true, "Success")
                },
                installWithSystemInstaller = { sysCalled = true }
            )

            coordinator.checkForUpdates(manual = true)
            assertTrue(coordinator.state.value.showDialog)

            coordinator.downloadAndInstallUpdate()
            assertFalse(dest.exists())
            assertFalse(coordinator.state.value.isDownloading)
            assertFalse(coordinator.state.value.isInstalling)
            assertTrue(coordinator.state.value.showDialog)
            assertEquals("签名不一致", coordinator.state.value.installError)
            assertFalse(rootCalled)
            assertFalse(sysCalled)
            assertTrue(messages.isEmpty())

            // In silent auto mode, verification failure also surfaces a snackbar message
            val silentMessages = mutableListOf<String>()
            val silentCoordinator = newCoordinator(
                scope = scope,
                destFile = dest,
                prefs = FakePreferences(autoSilentUpdate = true, rootSilentInstall = true),
                messages = silentMessages,
                fetchLatestRelease = { release("1.2.0") },
                verifyApk = { ApkVerificationResult(false, "签名不一致") },
                installWithRoot = {
                    rootCalled = true
                    RootInstallResult(true, "Success")
                },
                installWithSystemInstaller = { sysCalled = true }
            )
            silentCoordinator.checkForUpdates(manual = false)
            assertFalse(dest.exists())
            assertFalse(silentCoordinator.state.value.showDialog)
            assertEquals("签名不一致", silentCoordinator.state.value.installError)
            assertEquals(listOf("自动更新失败：签名不一致"), silentMessages)
            assertFalse(rootCalled)
            assertFalse(sysCalled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `root install failure falls back to system installer and hides dialog on success`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val messages = mutableListOf<String>()
            var sysInstalledFile: File? = null
            val coordinator = newCoordinator(
                scope = scope,
                destFile = dest,
                messages = messages,
                fetchLatestRelease = { release("1.2.0") },
                installWithRoot = { RootInstallResult(false, "no su") },
                installWithSystemInstaller = { file -> sysInstalledFile = file }
            )

            coordinator.checkForUpdates(manual = true)
            coordinator.downloadAndInstallUpdate()

            assertNotNull(sysInstalledFile)
            assertFalse(coordinator.state.value.isInstalling)
            assertFalse(coordinator.state.value.showDialog)
            assertNull(coordinator.state.value.installError)
            assertEquals(listOf("Root 静默安装失败，已切换系统安装器"), messages)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `system installer exception keeps dialog open with error and avoids misleading fallback snack`() =
        withTempFile { dest ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                // Root fallback -> system installer throws
                val messages = mutableListOf<String>()
                val coordinator = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = FakePreferences(rootSilentInstall = true),
                    messages = messages,
                    fetchLatestRelease = { release("1.2.0") },
                    installWithRoot = { RootInstallResult(false, "no su") },
                    installWithSystemInstaller = { throw IllegalStateException("未找到安装器") }
                )
                coordinator.checkForUpdates(manual = true)
                coordinator.downloadAndInstallUpdate()

                assertTrue(coordinator.state.value.showDialog)
                assertFalse(coordinator.state.value.isInstalling)
                assertEquals("未找到安装器", coordinator.state.value.installError)
                assertTrue(messages.isEmpty())

                // Direct system installer -> throws
                val directMessages = mutableListOf<String>()
                lateinit var directCoordinator: AppUpdateCoordinator
                directCoordinator = newCoordinator(
                    scope = scope,
                    destFile = dest,
                    prefs = FakePreferences(rootSilentInstall = false),
                    messages = directMessages,
                    fetchLatestRelease = { release("1.2.0") },
                    installWithSystemInstaller = {
                        assertTrue(directCoordinator.state.value.isInstalling)
                        directCoordinator.dismissUpdateDialog()
                        assertTrue(directCoordinator.state.value.showDialog)
                        throw IllegalStateException("FileProvider 错误")
                    }
                )
                directCoordinator.checkForUpdates(manual = true)
                directCoordinator.downloadAndInstallUpdate()

                assertTrue(directCoordinator.state.value.showDialog)
                assertFalse(directCoordinator.state.value.isDownloading)
                assertFalse(directCoordinator.state.value.isInstalling)
                assertEquals("FileProvider 错误", directCoordinator.state.value.installError)
                assertTrue(directMessages.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `duplicate check and download requests are rejected while busy, including during install`() =
        withTempFile { dest ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val fetchGate = CompletableDeferred<ReleaseInfo?>()
                    val downloadGate = CompletableDeferred<File>()
                    val rootGate = CompletableDeferred<RootInstallResult>()
                    val messages = mutableListOf<String>()
                    var fetchCalls = 0
                    var downloadCalls = 0

                    val coordinator = newCoordinator(
                        scope = scope,
                        destFile = dest,
                        messages = messages,
                        fetchLatestRelease = {
                            fetchCalls++
                            fetchGate.await()
                        },
                        downloadApk = { _, _, onProgress ->
                            downloadCalls++
                            onProgress(512L, 1024L)
                            downloadGate.await()
                        },
                        installWithRoot = { rootGate.await() }
                    )

                    coordinator.checkForUpdates(manual = true)
                    coordinator.checkForUpdates(manual = true)
                    coordinator.checkForUpdates(manual = false)
                    assertEquals(1, fetchCalls)
                    assertEquals(listOf("正在检查或下载更新中..."), messages)

                    fetchGate.complete(release("1.2.0"))
                    assertTrue(coordinator.state.value.showDialog)

                    messages.clear()
                    coordinator.downloadAndInstallUpdate()
                    coordinator.downloadAndInstallUpdate()
                    coordinator.dismissUpdateDialog()
                    assertEquals(1, downloadCalls)
                    assertTrue(coordinator.state.value.isDownloading)
                    assertTrue(coordinator.state.value.showDialog)
                    assertEquals(0.5f, coordinator.state.value.downloadProgress, 0.001f)

                    coordinator.checkForUpdates(manual = true)
                    assertEquals(1, fetchCalls)
                    assertEquals(listOf("正在检查或下载更新中..."), messages)

                    downloadGate.complete(dest.apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) })
                    assertFalse(coordinator.state.value.isDownloading)
                    assertTrue(coordinator.state.value.isInstalling)

                    messages.clear()
                    coordinator.dismissUpdateDialog()
                    assertTrue(coordinator.state.value.showDialog)
                    coordinator.checkForUpdates(manual = true)
                    assertEquals(1, fetchCalls)
                    assertEquals(listOf("正在检查或下载更新中..."), messages)

                    rootGate.complete(RootInstallResult(true, "Success"))
                    assertFalse(coordinator.state.value.isInstalling)
                    assertFalse(coordinator.state.value.showDialog)
                } finally {
                    scope.cancel()
                }
            }
        }

    @Test
    fun `cancelling active download resets flags and drops stale progress and fallback installer calls`() =
        withTempFile { dest ->
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val fetchGate = CompletableDeferred<ReleaseInfo?>()
                    val downloadGate = CompletableDeferred<File>()
                    val rootGate = CompletableDeferred<RootInstallResult>()
                    var capturedProgress: ((Long, Long) -> Unit)? = null
                    var sysInstallerCalled = false

                    val coordinator = newCoordinator(
                        scope = scope,
                        destFile = dest,
                        fetchLatestRelease = { fetchGate.await() },
                        downloadApk = { _, _, onProgress ->
                            capturedProgress = onProgress
                            downloadGate.await()
                        },
                        installWithRoot = { rootGate.await() },
                        installWithSystemInstaller = { sysInstallerCalled = true }
                    )

                    coordinator.checkForUpdates(manual = true)
                    fetchGate.complete(release("1.2.0"))
                    coordinator.downloadAndInstallUpdate()
                    assertTrue(coordinator.state.value.isDownloading)

                    coordinator.cancelActiveJobs()
                    assertFalse(coordinator.state.value.isDownloading)
                    assertFalse(coordinator.state.value.isInstalling)

                    // Stale progress callback after cancel must not mutate state
                    capturedProgress?.invoke(900L, 1000L)
                    assertEquals(0L, coordinator.state.value.downloadedBytes)

                    // Stale completion after cancel must not invoke system installer
                    downloadGate.complete(dest.apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) })
                    rootGate.complete(RootInstallResult(false, "no su"))
                    assertFalse(sysInstallerCalled)
                } finally {
                    scope.cancel()
                }
            }
        }

    @Test
    fun `repository preference update reuses normalization and falls back to default repo`() = withTempFile { dest ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val prefs = FakePreferences(defaultRepo = "owner/default-repo")
            val messages = mutableListOf<String>()
            val coordinator = newCoordinator(scope = scope, destFile = dest, prefs = prefs, messages = messages)

            assertEquals("owner/default-repo", coordinator.state.value.githubRepo)

            coordinator.updateGithubRepo("https://github.com/custom/repo/")
            assertEquals("custom/repo", prefs.githubRepoOverride)
            assertEquals("custom/repo", coordinator.state.value.githubRepo)
            assertEquals(listOf("更新仓库已设为：custom/repo"), messages)

            coordinator.updateGithubRepo("   ")
            assertEquals("owner/default-repo", coordinator.state.value.githubRepo)
        } finally {
            scope.cancel()
        }
    }
}
