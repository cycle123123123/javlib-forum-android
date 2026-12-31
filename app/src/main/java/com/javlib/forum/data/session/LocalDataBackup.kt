package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import com.javlib.forum.data.network.decodeTopicRecords
import com.javlib.forum.data.network.decodeVideoRecords
import com.javlib.forum.data.network.encodeTopicRecords
import com.javlib.forum.data.network.encodeVideoRecords
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

private const val BACKUP_FORMAT = "javlib-forum-backup"
private const val BACKUP_VERSION = 1

data class LocalBackupSnapshot(
    val version: Int = BACKUP_VERSION,
    val exportedAt: Long = 0L,
    val topicBookmarks: List<SavedTopicRecord> = emptyList(),
    val topicHistory: List<SavedTopicRecord> = emptyList(),
    val videoBookmarks: List<SavedVideoRecord> = emptyList(),
    val videoHistory: List<SavedVideoRecord> = emptyList(),
    val catalogSearchHistory: List<String> = emptyList(),
    val blockedAuthors: Set<String> = emptySet()
)

internal fun encodeLocalBackup(snapshot: LocalBackupSnapshot): String {
    val root = JSONObject().apply {
        put("format", BACKUP_FORMAT)
        put("version", snapshot.version)
        put("exportedAt", snapshot.exportedAt)
        put("topicBookmarks", JSONArray(encodeTopicRecords(snapshot.topicBookmarks)))
        put("topicHistory", JSONArray(encodeTopicRecords(snapshot.topicHistory)))
        put("videoBookmarks", JSONArray(encodeVideoRecords(snapshot.videoBookmarks)))
        put("videoHistory", JSONArray(encodeVideoRecords(snapshot.videoHistory)))
        put("catalogSearchHistory", JSONArray().apply {
            snapshot.catalogSearchHistory.forEach { if (it.isNotBlank()) put(it.trim()) }
        })
        put("blockedAuthors", JSONArray().apply {
            snapshot.blockedAuthors.forEach { if (it.isNotBlank()) put(it.trim()) }
        })
    }
    return root.toString(2)
}

internal fun readBackupText(input: InputStream, limit: Int = 16 * 1024 * 1024): String {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(count <= limit - output.size()) { "备份文件过大，请拆分后导入" }
        output.write(buffer, 0, count)
    }
    return output.toString("UTF-8")
}

internal fun decodeLocalBackup(raw: String): Result<LocalBackupSnapshot> {
    if (raw.isBlank()) {
        return Result.failure(IllegalArgumentException("备份文件内容为空"))
    }
    return runCatching {
        val obj = JSONObject(raw)
        if (obj.has("format")) {
            val fmt = obj.optString("format", "")
            if (fmt != BACKUP_FORMAT) {
                throw IllegalArgumentException("无法识别的备份格式：$fmt")
            }
        }
        val fields = listOf("topicBookmarks", "topicHistory", "videoBookmarks", "videoHistory", "catalogSearchHistory", "blockedAuthors")
        require(fields.any(obj::has)) { "未找到备份数据" }
        if (obj.has("format")) require(obj.has("version")) { "缺少备份版本" }
        if (obj.has("version")) require(obj.get("version") is Int) { "版本格式错误" }
        for (field in fields.filter(obj::has)) {
            val items = obj.optJSONArray(field) ?: error("无效的备份字段")
            for (i in 0 until items.length()) {
                val valid = when {
                    field.startsWith("topic") -> (items.optJSONObject(i)?.optInt("topicId") ?: 0) > 0
                    field.startsWith("video") -> (items.optJSONObject(i)?.opt("videoId") as? String)?.isNotBlank() == true
                    else -> items.opt(i) is String
                }
                require(valid) { "备份字段 $field 第 ${i + 1} 项无效" }
            }
        }
        val version = obj.optInt("version", BACKUP_VERSION)
        if (version !in 1..BACKUP_VERSION) {
            throw IllegalArgumentException("不支持的备份版本：$version")
        }
        val topicBookmarks = obj.optJSONArray("topicBookmarks")?.let { decodeTopicRecords(it.toString()) }.orEmpty()
        val topicHistory = obj.optJSONArray("topicHistory")?.let { decodeTopicRecords(it.toString()) }.orEmpty()
        val videoBookmarks = obj.optJSONArray("videoBookmarks")?.let { decodeVideoRecords(it.toString()) }.orEmpty()
        val videoHistory = obj.optJSONArray("videoHistory")?.let { decodeVideoRecords(it.toString()) }.orEmpty()
        val searchHistory = decodeStringList(obj.optJSONArray("catalogSearchHistory")).take(10)
        val blockedAuthors = decodeStringList(obj.optJSONArray("blockedAuthors")).toSet()

        LocalBackupSnapshot(
            version = version,
            exportedAt = obj.optLong("exportedAt", 0L),
            topicBookmarks = topicBookmarks,
            topicHistory = topicHistory,
            videoBookmarks = videoBookmarks,
            videoHistory = videoHistory,
            catalogSearchHistory = searchHistory,
            blockedAuthors = blockedAuthors
        )
    }.recoverCatching { err ->
        if (err is IllegalArgumentException) throw err
        throw IllegalArgumentException("备份文件解析失败，请确认是有效的 JSON 备份")
    }
}

private fun decodeStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    val result = mutableListOf<String>()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        val item = arr.optString(i, "").trim()
        if (item.isNotEmpty() && seen.add(item.lowercase())) {
            result += item
        }
    }
    return result
}

internal fun mergeBackupSnapshots(
    current: LocalBackupSnapshot,
    incoming: LocalBackupSnapshot
): LocalBackupSnapshot {
    val existingTopicIds = current.topicBookmarks.mapTo(mutableSetOf()) { it.topicId }
    val mergedTopicBookmarks = current.topicBookmarks +
        incoming.topicBookmarks.filter { existingTopicIds.add(it.topicId) }

    val mergedTopicHistory = (current.topicHistory + incoming.topicHistory)
        .groupBy { it.topicId }
        .values
        .map { group -> group.maxBy { it.updatedAt } }
        .sortedByDescending { it.updatedAt }
        .take(100)

    val existingVideoIds = current.videoBookmarks.mapTo(mutableSetOf()) { it.videoId }
    val mergedVideoBookmarks = current.videoBookmarks +
        incoming.videoBookmarks.filter { existingVideoIds.add(it.videoId) }

    val mergedVideoHistory = (current.videoHistory + incoming.videoHistory)
        .groupBy { it.videoId }
        .values
        .map { group -> group.maxBy { it.updatedAt } }
        .sortedByDescending { it.updatedAt }
        .take(100)

    val mergedSearchHistory = buildList<String> {
        (current.catalogSearchHistory + incoming.catalogSearchHistory).forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty() && none { it.equals(trimmed, ignoreCase = true) }) {
                add(trimmed)
            }
        }
    }.take(10)

    val mergedBlocked = (current.blockedAuthors + incoming.blockedAuthors)
        .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.toSet()

    return LocalBackupSnapshot(
        version = BACKUP_VERSION,
        exportedAt = maxOf(current.exportedAt, incoming.exportedAt),
        topicBookmarks = mergedTopicBookmarks,
        topicHistory = mergedTopicHistory,
        videoBookmarks = mergedVideoBookmarks,
        videoHistory = mergedVideoHistory,
        catalogSearchHistory = mergedSearchHistory,
        blockedAuthors = mergedBlocked
    )
}
