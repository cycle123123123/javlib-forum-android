package com.javlib.forum.data.session

import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.network.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch

internal class LocalForumRecords(
    private val store: SessionStore,
    private val scope: CoroutineScope
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    fun loadBookmarks() = store.loadBookmarks()

    fun loadHistory() = store.loadHistory()

    fun loadSearchHistory() = store.loadSearchHistory()

    fun saveBookmarks(records: List<SavedTopicRecord>) {
        scope.launch(writer) { store.saveBookmarks(records) }
    }

    fun saveHistory(records: List<SavedTopicRecord>) {
        scope.launch(writer) { store.saveHistory(records) }
    }

    fun saveSearchHistory(queries: List<String>) {
        scope.launch(writer) { store.saveSearchHistory(queries) }
    }
}
