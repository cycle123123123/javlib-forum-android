package com.javlib.forum

import android.app.Application
import android.os.Build
import android.util.Log
import android.webkit.WebView
import coil.Coil
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.javlib.forum.data.network.CatalogRepository
import com.javlib.forum.data.network.ForumRepository
import com.javlib.forum.data.network.SessionStore
import com.javlib.forum.data.session.AppStateStore
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.data.update.AppUpdatePreferences
import com.javlib.forum.data.update.AppUpdater
import java.io.File

class JavLibApplication : Application() {
    lateinit var sessionStore: SessionStore
        private set
    lateinit var repository: ForumRepository
        private set
    lateinit var catalogRepository: CatalogRepository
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
        repository = ForumRepository(sessionStore)
        catalogRepository = CatalogRepository(sessionStore, repository.webEngine)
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
            .build()
        Coil.setImageLoader(imageLoader)
    }
}
