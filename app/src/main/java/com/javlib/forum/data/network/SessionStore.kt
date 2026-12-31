package com.javlib.forum.data.network

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.session.LocalBackupSnapshot
import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    companion object {
        fun resolve(
            storedKey: String?,
            hasLegacyDarkMode: Boolean,
            legacyDarkMode: Boolean
        ): ThemeMode {
            entries.firstOrNull { it.key.equals(storedKey, ignoreCase = true) }?.let { return it }
            if (hasLegacyDarkMode) return if (legacyDarkMode) DARK else LIGHT
            return SYSTEM
        }
    }
}

internal fun normalizeMirrorHost(raw: String): String = raw.trim()
    .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
    .trimEnd('/')
    .lowercase(Locale.ROOT)
    .ifBlank { "www.f101w.com" }

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("javlib_forum_prefs", Context.MODE_PRIVATE)

    init {
        // Remove the obsolete copy without touching WebView's cookie store.
        if (prefs.contains("cached_cookies")) prefs.edit().remove("cached_cookies").apply()
        if (prefs.contains("search_history")) prefs.edit().remove("search_history").apply()
    }

    var mirrorHost: String
        get() = prefs.getString(KEY_MIRROR, "www.f101w.com") ?: "www.f101w.com"
        set(value) {
            val cleaned = normalizeMirrorHost(value)
            prefs.edit().putString(KEY_MIRROR, cleaned).apply()
        }

    var languagePath: String
        get() = prefs.getString(KEY_LANG, "cn") ?: "cn"
        set(value) = prefs.edit().putString(KEY_LANG, value).apply()

    var textOnlyMode: Boolean
        get() = prefs.getBoolean(KEY_TEXT_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_TEXT_ONLY, value).apply()

    var themeMode: ThemeMode
        get() = ThemeMode.resolve(
            storedKey = prefs.getString(KEY_THEME_MODE, null),
            hasLegacyDarkMode = prefs.contains(KEY_DARK_MODE),
            legacyDarkMode = prefs.getBoolean(KEY_DARK_MODE, false)
        )
        set(value) {
            prefs.edit()
                .putString(KEY_THEME_MODE, value.key)
                .putBoolean(KEY_DARK_MODE, value == ThemeMode.DARK)
                .apply()
        }

    var darkMode: Boolean
        get() = themeMode == ThemeMode.DARK
        set(value) {
            themeMode = if (value) ThemeMode.DARK else ThemeMode.LIGHT
        }

    var autoCheckUpdate: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CHECK_UPDATE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATE, value).apply()

    var rootSilentInstall: Boolean
        get() = prefs.getBoolean(KEY_ROOT_SILENT_INSTALL, true)
        set(value) = prefs.edit().putBoolean(KEY_ROOT_SILENT_INSTALL, value).apply()

    var autoSilentUpdate: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SILENT_UPDATE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SILENT_UPDATE, value).apply()

    var githubRepoOverride: String
        get() = prefs.getString(KEY_GITHUB_REPO, "") ?: ""
        set(value) {
            val cleaned = value.trim().removePrefix("https://github.com/").trim('/')
            prefs.edit().putString(KEY_GITHUB_REPO, cleaned).apply()
        }

    val effectiveGithubRepo: String
        get() = githubRepoOverride.ifBlank { BuildConfig.GITHUB_REPO }

    @Volatile
    private var accountName = ""
    internal val blockOwner: String get() = "$mirrorHost/${accountName.lowercase(Locale.ROOT)}"

    internal fun selectBlockOwner(username: String): Set<String> {
        accountName = username
        return siteBlocks() + importedBlocks()
    }

    internal fun importedBlocks(owner: String = blockOwner): Set<String> =
        prefs.getStringSet("local_blocks/$owner", null).orEmpty().toSet()

    internal fun removeImportedBlock(name: String) {
        prefs.edit().putStringSet("local_blocks/$blockOwner",
            importedBlocks().filterNot { it.equals(name, true) }.toSet()).apply()
    }

    internal fun siteBlocks() = blacklistCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    // Old unscoped preferences remain untouched. Only reuse a web snapshot for its known owner.
    internal val canReadWebBlocks: Boolean
        get() = accountName.isNotBlank() && prefs.getString("web_blocks_owner/$mirrorHost", blockOwner) == blockOwner

    internal fun markWebBlocksOwner(pending: Boolean = false) {
        prefs.edit().putString("web_blocks_owner/$mirrorHost", if (pending) "pending" else blockOwner).apply()
    }

    var blacklistCsv: String
        get() = prefs.getString("$KEY_BLACKLIST_CSV/$blockOwner", "").orEmpty()
        set(value) = prefs.edit().putString("$KEY_BLACKLIST_CSV/$blockOwner", value).apply()

    internal fun commitBackup(snapshot: LocalBackupSnapshot, owner: String, local: Set<String>): Boolean {
        val editor = prefs.edit()
            .putString(KEY_BOOKMARKS, encodeTopicRecords(snapshot.topicBookmarks))
            .putString(KEY_HISTORY, encodeTopicRecords(snapshot.topicHistory))
            .putString(KEY_VIDEO_BOOKMARKS, encodeVideoRecords(snapshot.videoBookmarks))
            .putString(KEY_VIDEO_HISTORY, encodeVideoRecords(snapshot.videoHistory))
            .putString(KEY_CATALOG_SEARCH_HISTORY, JSONArray(snapshot.catalogSearchHistory).toString())
            .putStringSet("local_blocks/$owner", local)
        check(owner == blockOwner) { "帐号已变化，请重新导入" }
        return editor.commit()
    }

    private val defaultUa: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrDefault(
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            )
    }

    var userAgent: String
        get() = prefs.getString(KEY_UA, null)?.ifBlank { null } ?: defaultUa
        set(value) {
            if (value.isNotBlank()) {
                prefs.edit().putString(KEY_UA, value).apply()
            }
        }

    val baseOrigin: String
        get() = "https://$mirrorHost"

    val baseLangUrl: String
        get() = "https://$mirrorHost/$languagePath/"

    fun buildUrl(relativePath: String): String {
        if (relativePath.startsWith("http://") || relativePath.startsWith("https://")) {
            return relativePath
        }
        if (relativePath.startsWith("/")) {
            return "$baseOrigin$relativePath"
        }
        if (relativePath.startsWith("../")) {
            return "$baseOrigin/${relativePath.removePrefix("../")}"
        }
        return "$baseLangUrl${relativePath.removePrefix("./")}"
    }

    fun syncFromWebView(runtimeUa: String? = null) {
        if (!runtimeUa.isNullOrBlank()) {
            userAgent = runtimeUa
        }
        runCatching { CookieManager.getInstance().flush() }
    }

    fun loadBookmarks(): List<SavedTopicRecord> = decodeTopicRecords(prefs.getString(KEY_BOOKMARKS, null))

    fun saveBookmarks(list: List<SavedTopicRecord>) {
        prefs.edit().putString(KEY_BOOKMARKS, encodeTopicRecords(list)).apply()
    }

    fun loadHistory(): List<SavedTopicRecord> = decodeTopicRecords(prefs.getString(KEY_HISTORY, null))

    fun saveHistory(list: List<SavedTopicRecord>) {
        prefs.edit().putString(KEY_HISTORY, encodeTopicRecords(list)).apply()
    }

    fun loadVideoBookmarks(): List<SavedVideoRecord> = decodeVideoRecords(prefs.getString(KEY_VIDEO_BOOKMARKS, null))

    fun saveVideoBookmarks(list: List<SavedVideoRecord>) {
        prefs.edit().putString(KEY_VIDEO_BOOKMARKS, encodeVideoRecords(list)).apply()
    }

    fun loadVideoHistory(): List<SavedVideoRecord> = decodeVideoRecords(prefs.getString(KEY_VIDEO_HISTORY, null))

    fun saveVideoHistory(list: List<SavedVideoRecord>) {
        prefs.edit().putString(KEY_VIDEO_HISTORY, encodeVideoRecords(list)).apply()
    }

    fun loadCatalogSearchHistory(): List<String> {
        val raw = prefs.getString(KEY_CATALOG_SEARCH_HISTORY, null)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty() && list.none { it.equals(item, ignoreCase = true) }) {
                    list += item
                }
            }
            list.take(10)
        }.getOrDefault(emptyList())
    }

    fun saveCatalogSearchHistory(list: List<String>) {
        val arr = JSONArray()
        list.take(10).forEach { arr.put(it) }
        prefs.edit().putString(KEY_CATALOG_SEARCH_HISTORY, arr.toString()).apply()
    }

    companion object {
        private const val KEY_MIRROR = "mirror_host"
        private const val KEY_LANG = "lang_path"
        private const val KEY_TEXT_ONLY = "text_only"
        private const val KEY_UA = "webview_ua"
        private const val KEY_BLACKLIST_CSV = "blacklist_csv"
        private const val KEY_BOOKMARKS = "saved_bookmarks"
        private const val KEY_HISTORY = "saved_history"
        private const val KEY_VIDEO_BOOKMARKS = "saved_video_bookmarks"
        private const val KEY_VIDEO_HISTORY = "saved_video_history"
        private const val KEY_CATALOG_SEARCH_HISTORY = "catalog_search_history"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
        private const val KEY_ROOT_SILENT_INSTALL = "root_silent_install"
        private const val KEY_AUTO_SILENT_UPDATE = "auto_silent_update"
        private const val KEY_GITHUB_REPO = "github_repo_override"
    }
}

internal fun encodeTopicRecords(list: List<SavedTopicRecord>): String {
    val arr = JSONArray()
    list.forEach { rec ->
        arr.put(
            JSONObject().apply {
                put("topicId", rec.topicId)
                put("boardId", rec.boardId)
                put("boardName", rec.boardName)
                put("title", rec.title)
                put("author", rec.author)
                put("lastPage", rec.lastPage)
                put("updatedAt", rec.updatedAt)
                put("lastKnownTotalPages", rec.lastKnownTotalPages)
                put("lastKnownPostCount", rec.lastKnownPostCount)
                put("latestTotalPages", rec.latestTotalPages)
                put("latestPostCount", rec.latestPostCount)
                put("hasUpdate", rec.hasUpdate)
            }
        )
    }
    return arr.toString()
}

internal fun decodeTopicRecords(raw: String?): List<SavedTopicRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        val list = mutableListOf<SavedTopicRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tid = o.optInt("topicId", 0)
            if (tid <= 0) continue
            val lastPage = o.optInt("lastPage", 1).coerceAtLeast(1)
            list += SavedTopicRecord(
                topicId = tid,
                boardId = o.optInt("boardId", 11),
                boardName = o.optString("boardName", "大众论坛"),
                title = o.optString("title", "主题 #$tid"),
                author = o.optString("author", ""),
                lastPage = lastPage,
                updatedAt = o.optLong("updatedAt", 0L),
                lastKnownTotalPages = o.optInt("lastKnownTotalPages", lastPage).coerceAtLeast(1),
                lastKnownPostCount = o.optInt("lastKnownPostCount", 0).coerceAtLeast(0),
                latestTotalPages = o.optInt("latestTotalPages", 0).coerceAtLeast(0),
                latestPostCount = o.optInt("latestPostCount", 0).coerceAtLeast(0),
                hasUpdate = o.optBoolean("hasUpdate", false)
            )
        }
        list
    }.getOrDefault(emptyList())
}

internal fun encodeVideoRecords(list: List<SavedVideoRecord>): String {
    val arr = JSONArray()
    list.forEach { rec ->
        if (rec.videoId.isBlank()) return@forEach
        arr.put(
            JSONObject().apply {
                put("videoId", rec.videoId)
                put("code", rec.code)
                put("title", rec.title)
                put("coverUrl", rec.coverUrl)
                put("releaseDate", rec.releaseDate)
                put("score", rec.score)
                put("updatedAt", rec.updatedAt)
            }
        )
    }
    return arr.toString()
}

internal fun decodeVideoRecords(raw: String?): List<SavedVideoRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        val list = mutableListOf<SavedVideoRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vid = o.optString("videoId", "").trim()
            if (vid.isEmpty()) continue
            list += SavedVideoRecord(
                videoId = vid,
                code = o.optString("code", ""),
                title = o.optString("title", "").ifBlank { vid },
                coverUrl = o.optString("coverUrl", ""),
                releaseDate = o.optString("releaseDate", ""),
                score = o.optString("score", ""),
                updatedAt = o.optLong("updatedAt", 0L)
            )
        }
        list
    }.getOrDefault(emptyList())
}
