package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import com.javlib.forum.data.network.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class LocalForumRecords(
    private val store: SessionStore,
    private val scope: CoroutineScope
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private val imports = Mutex()

    suspend fun <T> importBackup(block: suspend () -> T): T =
        scope.async(writer) { imports.withLock { block() } }.await()

    fun loadBookmarks() = store.loadBookmarks()

    fun loadHistory() = store.loadHistory()

    fun loadVideoBookmarks() = store.loadVideoBookmarks()

    fun loadVideoHistory() = store.loadVideoHistory()

    fun saveBookmarks(records: List<SavedTopicRecord>) {
        scope.launch(writer) { store.saveBookmarks(records) }
    }

    fun saveHistory(records: List<SavedTopicRecord>) {
        scope.launch(writer) { store.saveHistory(records) }
    }

    fun saveVideoBookmarks(records: List<SavedVideoRecord>) {
        scope.launch(writer) { store.saveVideoBookmarks(records) }
    }

    fun saveVideoHistory(records: List<SavedVideoRecord>) {
        scope.launch(writer) { store.saveVideoHistory(records) }
    }
}
