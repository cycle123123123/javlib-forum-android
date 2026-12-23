package com.javlib.forum

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import coil.Coil
import coil.EventListener
import coil.ImageLoader
import coil.decode.Decoder
import coil.decode.DecodeResult
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.memory.MemoryCache
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.Options
import coil.request.SuccessResult
import com.javlib.forum.data.network.ForumRepository
import com.javlib.forum.data.network.SessionStore
import com.javlib.forum.data.session.AppStateStore
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.data.update.AppUpdatePreferences
import com.javlib.forum.data.update.AppUpdater
import java.io.File
import java.security.MessageDigest

class JavLibApplication : Application() {
    lateinit var sessionStore: SessionStore
        private set
    lateinit var repository: ForumRepository
        private set
    lateinit var appStateStore: AppStateStore
        private set
    lateinit var appUpdateCoordinator: AppUpdateCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        sessionStore = SessionStore(this)
        repository = ForumRepository(this, sessionStore)
        appStateStore = AppStateStore(sessionStore, repository)
        appUpdateCoordinator = AppUpdateCoordinator(
            preferences = object : AppUpdatePreferences {
                override var autoCheckUpdate: Boolean
                    get() = sessionStore.autoCheckUpdate
                    set(value) { sessionStore.autoCheckUpdate = value }
                override var rootSilentInstall: Boolean
                    get() = sessionStore.rootSilentInstall
                    set(value) { sessionStore.rootSilentInstall = value }
                override var autoSilentUpdate: Boolean
                    get() = sessionStore.autoSilentUpdate
                    set(value) { sessionStore.autoSilentUpdate = value }
                override var githubRepoOverride: String
                    get() = sessionStore.githubRepoOverride
                    set(value) { sessionStore.githubRepoOverride = value }
                override val effectiveGithubRepo: String
                    get() = sessionStore.effectiveGithubRepo
            },
            currentVersionName = BuildConfig.VERSION_NAME,
            apkDestFile = File(File(cacheDir, "updates"), "javlib-forum-update.apk"),
            showMessage = appStateStore::showSnack,
            fetchLatestRelease = { repo ->
                AppUpdater.fetchLatestRelease(AppUpdater.updaterHttpClient, repo)
            },
            isNewerVersion = AppUpdater::isNewerVersion,
            downloadApk = { apkUrl, destFile, onProgress ->
                AppUpdater.downloadApk(AppUpdater.updaterHttpClient, apkUrl, destFile, onProgress)
            },
            verifyApk = { file -> AppUpdater.verifyDownloadedApk(this, file) },
            installWithRoot = { file -> AppUpdater.installApkWithRoot(file) },
            installWithSystemInstaller = { file -> AppUpdater.installApkWithSystemInstaller(this, file) },
            onLogWarn = { msg, err -> Log.w("JavLibForum", msg, err) }
        )

        val imageLoader = ImageLoader.Builder(this)
            .okHttpClient(repository.httpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(256L * 1024L * 1024L)
                    .build()
            }
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .crossfade(false)
            .allowHardware(false)
            .apply {
                if (BuildConfig.DEBUG) {
                    eventListenerFactory(EventListener.Factory { request ->
                        val rawUrl = request.data?.toString().orEmpty()
                        val host = runCatching { Uri.parse(rawUrl).host }.getOrNull().orEmpty().ifBlank { "unknown" }
                        val digest = sha256Prefix(rawUrl)
                        object : EventListener {
                            private var startMs = 0L
                            private var fetchStartMs = 0L
                            private var fetchMs = -1L
                            private var decodeStartMs = 0L
                            private var decodeMs = -1L

                            override fun onStart(request: ImageRequest) {
                                startMs = SystemClock.elapsedRealtime()
                            }

                            override fun fetchStart(request: ImageRequest, fetcher: Fetcher, options: Options) {
                                fetchStartMs = SystemClock.elapsedRealtime()
                            }

                            override fun fetchEnd(
                                request: ImageRequest,
                                fetcher: Fetcher,
                                options: Options,
                                result: FetchResult?
                            ) {
                                if (fetchStartMs > 0L) {
                                    fetchMs = SystemClock.elapsedRealtime() - fetchStartMs
                                }
                            }

                            override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
                                decodeStartMs = SystemClock.elapsedRealtime()
                            }

                            override fun decodeEnd(
                                request: ImageRequest,
                                decoder: Decoder,
                                options: Options,
                                result: DecodeResult?
                            ) {
                                if (decodeStartMs > 0L) {
                                    decodeMs = SystemClock.elapsedRealtime() - decodeStartMs
                                }
                            }

                            override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                                val elapsedMs = if (startMs > 0L) SystemClock.elapsedRealtime() - startMs else -1L
                                Log.d(
                                    "JavLibForum",
                                    "Coil success host=$host id=$digest dataSource=${result.dataSource} elapsedMs=$elapsedMs fetchMs=$fetchMs decodeMs=$decodeMs"
                                )
                            }

                            override fun onCancel(request: ImageRequest) {
                                val elapsedMs = if (startMs > 0L) SystemClock.elapsedRealtime() - startMs else -1L
                                Log.d(
                                    "JavLibForum",
                                    "Coil cancel host=$host id=$digest elapsedMs=$elapsedMs fetchMs=$fetchMs decodeMs=$decodeMs"
                                )
                            }

                            override fun onError(request: ImageRequest, result: ErrorResult) {
                                val elapsedMs = if (startMs > 0L) SystemClock.elapsedRealtime() - startMs else -1L
                                val errType = result.throwable.javaClass.simpleName
                                val safeMsg = result.throwable.message.orEmpty()
                                    .replace(Regex("https?://[^\\s]+"), "<url>")
                                Log.w(
                                    "JavLibForum",
                                    "Coil error host=$host id=$digest elapsedMs=$elapsedMs fetchMs=$fetchMs decodeMs=$decodeMs err=$errType: $safeMsg"
                                )
                            }
                        }
                    })
                }
            }
            .build()
        Coil.setImageLoader(imageLoader)
    }

    private fun sha256Prefix(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.take(5).joinToString("") { "%02x".format(it) }
    }
}
