package com.patchbrush.tv

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import core.review.Review
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The unfinished review of each folder. */
class ReviewStore(private val data: DataStore<Preferences>) {
    private val lock = Mutex()

    private fun key(folder: Long) = stringPreferencesKey("folder_$folder")

    /** Waits for a verdict that is still being written. */
    suspend fun load(folder: Long): String? = lock.withLock { data.data.first()[key(folder)] }

    /** Null forgets the review. The last verdict is also kept when the screen closes right after it. */
    suspend fun save(folder: Long, review: Review?) = withContext(NonCancellable) {
        lock.withLock {
            data.edit { if (review == null) it.remove(key(folder)) else it[key(folder)] = review.save() }
        }
    }
}
