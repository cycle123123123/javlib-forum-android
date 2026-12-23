package com.javlib.forum.data.network

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.model.SavedTopicRecord
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal fun normalizeMirrorHost(raw: String): String = raw.trim()
    .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
    .trimEnd('/')
    .lowercase(Locale.ROOT)
    .ifBlank { "www.f101w.com" }

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("javlib_forum_prefs", Context.MODE_PRIVATE)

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

    var darkMode: Boolean
        get() = prefs.getBoolean(KEY_DARK_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_DARK_MODE, value).apply()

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

    var blacklistCsv: String
        get() = prefs.getString(KEY_BLACKLIST_CSV, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BLACKLIST_CSV, value).apply()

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

    private var cachedCookies: Map<String, String> = loadSavedCookieMap()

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

    /**
     * Collects and merges cookies across full URL, www host, and apex domain
     * from Android CookieManager, plus in-memory/persisted fallback.
     */
    fun getMergedCookies(url: String = baseLangUrl): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        merged.putAll(cachedCookies)

        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
        if (cm != null) {
            val bareHost = mirrorHost.removePrefix("www.")
            val candidates = listOf(
                "https://$bareHost/",
                "https://$mirrorHost/",
                baseLangUrl,
                url
            ).distinct()

            for (candidate in candidates) {
                val raw = runCatching { cm.getCookie(candidate) }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    parseCookieHeader(raw).forEach { (k, v) -> merged[k] = v }
                }
            }
        }
        return merged
    }

    fun getCookieHeader(url: String = baseLangUrl): String? {
        val merged = getMergedCookies(url)
        if (merged.isEmpty()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun syncFromWebView(url: String, runtimeUa: String? = null) {
        if (!runtimeUa.isNullOrBlank()) {
            userAgent = runtimeUa
        }
        flushCookies()
        val merged = getMergedCookies(url)
        if (merged.isNotEmpty()) {
            cachedCookies = merged
            saveCookieMap(merged)
        }
    }

    fun saveSetCookie(url: String, setCookieHeader: String) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setCookie(url, setCookieHeader)
            cm.flush()
        }
        val firstPart = setCookieHeader.substringBefore(';').trim()
        val eqIdx = firstPart.indexOf('=')
        if (eqIdx > 0) {
            val name = firstPart.substring(0, eqIdx).trim()
            val value = firstPart.substring(eqIdx + 1).trim()
            val updated = LinkedHashMap(cachedCookies)
            if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                updated.remove(name)
            } else {
                updated[name] = value
            }
            cachedCookies = updated
            saveCookieMap(updated)
        }
    }

    fun flushCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun clearCookies() {
        cachedCookies = emptyMap()
        prefs.edit().remove(KEY_CACHED_COOKIES).apply()
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
    }

    private fun parseCookieHeader(header: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        header.split(";").forEach { part ->
            val trimmed = part.trim()
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val k = trimmed.substring(0, idx).trim()
                val v = trimmed.substring(idx + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    private fun saveCookieMap(map: Map<String, String>) {
        val serialized = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
        prefs.edit().putString(KEY_CACHED_COOKIES, serialized).apply()
    }

    private fun loadSavedCookieMap(): Map<String, String> {
        val raw = prefs.getString(KEY_CACHED_COOKIES, null) ?: return emptyMap()
        return parseCookieHeader(raw)
    }

    fun loadBookmarks(): List<SavedTopicRecord> = decodeTopicRecords(prefs.getString(KEY_BOOKMARKS, null))

    fun saveBookmarks(list: List<SavedTopicRecord>) {
        prefs.edit().putString(KEY_BOOKMARKS, encodeTopicRecords(list)).apply()
    }

    fun loadHistory(): List<SavedTopicRecord> = decodeTopicRecords(prefs.getString(KEY_HISTORY, null))

    fun saveHistory(list: List<SavedTopicRecord>) {
        prefs.edit().putString(KEY_HISTORY, encodeTopicRecords(list)).apply()
    }

    fun loadSearchHistory(): List<String> {
        val raw = prefs.getString(KEY_SEARCH_HISTORY, null)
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

    fun saveSearchHistory(list: List<String>) {
        val arr = JSONArray()
        list.take(10).forEach { arr.put(it) }
        prefs.edit().putString(KEY_SEARCH_HISTORY, arr.toString()).apply()
    }

    private fun encodeTopicRecords(list: List<SavedTopicRecord>): String {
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

    private fun decodeTopicRecords(raw: String?): List<SavedTopicRecord> {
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

    companion object {
        private const val KEY_MIRROR = "mirror_host"
        private const val KEY_LANG = "lang_path"
        private const val KEY_TEXT_ONLY = "text_only"
        private const val KEY_UA = "webview_ua"
        private const val KEY_CACHED_COOKIES = "cached_cookies"
        private const val KEY_BLACKLIST_CSV = "blacklist_csv"
        private const val KEY_BOOKMARKS = "saved_bookmarks"
        private const val KEY_HISTORY = "saved_history"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val KEY_DARK_MODE = "dark_mode"
        private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
        private const val KEY_ROOT_SILENT_INSTALL = "root_silent_install"
        private const val KEY_AUTO_SILENT_UPDATE = "auto_silent_update"
        private const val KEY_GITHUB_REPO = "github_repo_override"
    }
}
