package com.javlib.forum.data.update

import com.javlib.forum.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

interface AppUpdatePreferences {
    var autoCheckUpdate: Boolean
    var rootSilentInstall: Boolean
    var autoSilentUpdate: Boolean
    var githubRepoOverride: String
    val effectiveGithubRepo: String
}

data class AppUpdateState(
    val autoCheckUpdate: Boolean = true,
    val rootSilentInstall: Boolean = true,
    val autoSilentUpdate: Boolean = false,
    val githubRepo: String = BuildConfig.GITHUB_REPO,
    val isChecking: Boolean = false,
    val availableRelease: ReleaseInfo? = null,
    val showDialog: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val isInstalling: Boolean = false,
    val installError: String? = null
)

class AppUpdateCoordinator(
    private val preferences: AppUpdatePreferences,
    private val currentVersionName: String,
    private val apkDestFile: File,
    private val showMessage: (String) -> Unit,
    private val fetchLatestRelease: suspend (repo: String) -> ReleaseInfo?,
    private val isNewerVersion: (remoteVersion: String, currentVersion: String) -> Boolean = AppUpdater::isNewerVersion,
    private val downloadApk: suspend (
        apkUrl: String,
        destFile: File,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) -> File,
    private val verifyApk: suspend (apkFile: File) -> ApkVerificationResult,
    private val installWithRoot: suspend (apkFile: File) -> RootInstallResult,
    private val installWithSystemInstaller: (apkFile: File) -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val onLogWarn: (String, Throwable?) -> Unit = { _, _ -> }
) {
    private val lock = Any()
    private val startupCheckAttempted = AtomicBoolean(false)
    private var checkGeneration = 0L
    private var downloadGeneration = 0L
    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    private val _state = MutableStateFlow(
        AppUpdateState(
            autoCheckUpdate = preferences.autoCheckUpdate,
            rootSilentInstall = preferences.rootSilentInstall,
            autoSilentUpdate = preferences.autoSilentUpdate,
            githubRepo = preferences.effectiveGithubRepo
        )
    )
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    fun toggleAutoCheckUpdate(enabled: Boolean) {
        preferences.autoCheckUpdate = enabled
        _state.update { it.copy(autoCheckUpdate = enabled) }
    }

    fun toggleRootSilentInstall(enabled: Boolean) {
        preferences.rootSilentInstall = enabled
        _state.update { it.copy(rootSilentInstall = enabled) }
    }

    fun toggleAutoSilentUpdate(enabled: Boolean) {
        preferences.autoSilentUpdate = enabled
        _state.update { it.copy(autoSilentUpdate = enabled) }
    }

    fun updateGithubRepo(repo: String) {
        val (effective, obsoleteCheck) = synchronized(lock) {
            val current = _state.value
            if (current.isDownloading || current.isInstalling) return
            preferences.githubRepoOverride = repo
            val effective = preferences.effectiveGithubRepo
            if (effective == current.githubRepo) return
            val obsoleteCheck = checkJob
            checkGeneration++
            checkJob = null
            _state.update {
                it.copy(
                    githubRepo = effective,
                    isChecking = false,
                    availableRelease = null,
                    showDialog = false,
                    installError = null
                )
            }
            effective to obsoleteCheck
        }
        obsoleteCheck?.cancel()
        showMessage("更新仓库已设为：$effective")
    }

    fun dismissUpdateDialog() {
        synchronized(lock) {
            if (_state.value.isDownloading || _state.value.isInstalling) return
            _state.update { it.copy(showDialog = false, installError = null) }
        }
    }

    fun checkForUpdatesOnStartup() {
        if (!startupCheckAttempted.compareAndSet(false, true)) return
        if (!_state.value.autoCheckUpdate) return
        checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean) {
        var busy = false
        val job: Job? = synchronized(lock) {
            val current = _state.value
            if (
                current.isChecking ||
                current.isDownloading ||
                current.isInstalling ||
                checkJob?.isActive == true ||
                downloadJob?.isActive == true
            ) {
                busy = true
                null
            } else {
                val repo = current.githubRepo.ifBlank { preferences.effectiveGithubRepo }
                val gen = ++checkGeneration
                _state.update { it.copy(isChecking = true, installError = null) }
                createCheckJobLocked(manual = manual, repo = repo, gen = gen).also { checkJob = it }
            }
        }
        if (busy) {
            if (manual) showMessage("正在检查或下载更新中...")
            return
        }
        job?.start()
    }

    fun downloadAndInstallUpdate() {
        val job: Job = synchronized(lock) {
            val current = _state.value
            val release = current.availableRelease ?: return
            if (
                current.isChecking ||
                current.isDownloading ||
                current.isInstalling ||
                checkJob?.isActive == true ||
                downloadJob?.isActive == true
            ) {
                return
            }
            _state.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = release.apkSizeBytes,
                    installError = null
                )
            }
            createDownloadJobLocked(release)
        }
        job.start()
    }

    internal fun cancelActiveJobs() {
        val toCancel = synchronized(lock) {
            val c = checkJob
            val d = downloadJob
            checkGeneration++
            downloadGeneration++
            checkJob = null
            downloadJob = null
            _state.update {
                it.copy(
                    isChecking = false,
                    isDownloading = false,
                    isInstalling = false
                )
            }
            listOfNotNull(c, d)
        }
        toCancel.forEach { it.cancel() }
    }

    private fun createCheckJobLocked(manual: Boolean, repo: String, gen: Long): Job =
        scope.launch(start = CoroutineStart.LAZY) {
            try {
                val release = fetchLatestRelease(repo)
                if (release == null) {
                    val accepted = synchronized(lock) {
                        if (gen != checkGeneration) return@synchronized false
                        checkJob = null
                        _state.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = null,
                                showDialog = false
                            )
                        }
                        true
                    }
                    if (accepted && manual) {
                        showMessage("仓库暂未发布任何 Release 版本")
                    }
                    return@launch
                }

                val hasNewer = isNewerVersion(release.versionName, currentVersionName)
                if (!hasNewer) {
                    val accepted = synchronized(lock) {
                        if (gen != checkGeneration) return@synchronized false
                        checkJob = null
                        _state.update {
                            it.copy(
                                isChecking = false,
                                availableRelease = null,
                                showDialog = false
                            )
                        }
                        true
                    }
                    if (accepted && manual) {
                        showMessage("当前已是最新版本 v$currentVersionName")
                    }
                    return@launch
                }

                val autoDownloadJob: Job? = synchronized(lock) {
                    if (gen != checkGeneration) return@synchronized null
                    checkJob = null
                    val current = _state.value
                    val shouldSilentAuto = !manual &&
                        current.autoSilentUpdate &&
                        current.rootSilentInstall
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = release,
                            showDialog = !shouldSilentAuto,
                            isDownloading = shouldSilentAuto,
                            downloadProgress = if (shouldSilentAuto) 0f else it.downloadProgress,
                            downloadedBytes = if (shouldSilentAuto) 0L else it.downloadedBytes,
                            totalBytes = if (shouldSilentAuto) release.apkSizeBytes else it.totalBytes,
                            installError = if (shouldSilentAuto) null else it.installError
                        )
                    }
                    if (shouldSilentAuto) {
                        createDownloadJobLocked(release)
                    } else {
                        null
                    }
                }
                autoDownloadJob?.start()
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (gen == checkGeneration) {
                        checkJob = null
                        _state.update { it.copy(isChecking = false) }
                    }
                }
                throw e
            } catch (e: Exception) {
                val accepted = synchronized(lock) {
                    if (gen != checkGeneration) return@synchronized false
                    checkJob = null
                    _state.update { it.copy(isChecking = false) }
                    true
                }
                if (accepted) {
                    onLogWarn("checkForUpdates failed: ${e.message}", e)
                    if (manual) {
                        showMessage(e.message ?: "检查更新失败")
                    }
                }
            }
        }

    private fun createDownloadJobLocked(release: ReleaseInfo): Job {
        val gen = ++downloadGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val file = downloadApk(release.apkUrl, apkDestFile) { downloaded, total ->
                    val effectiveTotal = if (total > 0L) total else release.apkSizeBytes
                    val progress = if (effectiveTotal > 0L) {
                        (downloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    synchronized(lock) {
                        if (gen != downloadGeneration) return@downloadApk
                        _state.update { s ->
                            s.copy(
                                downloadedBytes = downloaded,
                                totalBytes = effectiveTotal,
                                downloadProgress = progress
                            )
                        }
                    }
                }

                val verification = verifyApk(file)
                synchronized(lock) {
                    if (gen != downloadGeneration) return@launch
                }
                if (!verification.valid) {
                    runCatching { if (file.exists()) file.delete() }
                    throw IOException(verification.errorMessage ?: "安装包校验失败")
                }

                val useRoot = synchronized(lock) {
                    if (gen != downloadGeneration) return@launch
                    val shouldUseRoot = _state.value.rootSilentInstall
                    _state.update {
                        it.copy(
                            isDownloading = false,
                            isInstalling = true,
                            downloadProgress = 1f
                        )
                    }
                    shouldUseRoot
                }

                if (useRoot) {
                    val rootRes = installWithRoot(file)
                    val stillCurrent = synchronized(lock) { gen == downloadGeneration }
                    if (!stillCurrent) return@launch
                    if (rootRes.success) {
                        val accepted = synchronized(lock) {
                            if (gen != downloadGeneration) return@synchronized false
                            downloadJob = null
                            _state.update { it.copy(isInstalling = false, showDialog = false) }
                            true
                        }
                        if (accepted) {
                            showMessage("Root 静默安装成功，正在重启...")
                        }
                    } else {
                        installWithSystemInstaller(file)
                        val accepted = synchronized(lock) {
                            if (gen != downloadGeneration) return@synchronized false
                            downloadJob = null
                            _state.update { it.copy(isInstalling = false, showDialog = false) }
                            true
                        }
                        if (accepted) {
                            showMessage("Root 静默安装失败，已切换系统安装器")
                        }
                    }
                } else {
                    installWithSystemInstaller(file)
                    synchronized(lock) {
                        if (gen != downloadGeneration) return@launch
                        downloadJob = null
                        _state.update { it.copy(isInstalling = false, showDialog = false) }
                    }
                }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (gen == downloadGeneration) {
                        downloadJob = null
                        _state.update { it.copy(isDownloading = false, isInstalling = false) }
                    }
                }
                throw e
            } catch (e: Exception) {
                var dialogVisible = true
                val accepted = synchronized(lock) {
                    if (gen != downloadGeneration) return@synchronized false
                    downloadJob = null
                    _state.update {
                        it.copy(
                            isDownloading = false,
                            isInstalling = false,
                            installError = e.message ?: "更新失败"
                        )
                    }
                    dialogVisible = _state.value.showDialog
                    true
                }
                if (accepted) {
                    onLogWarn("downloadAndInstallUpdate failed: ${e.message}", e)
                    if (!dialogVisible) {
                        showMessage("自动更新失败：${e.message ?: "请检查网络"}")
                    }
                }
            }
        }
        downloadJob = job
        return job
    }
}
