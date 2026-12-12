package com.trydent.files.core.update

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private val Context.updateStore by preferencesDataStore("updates")

/**
 * What the updater remembers between runs, in its own store (not part of settings export): the last
 * offered release, the skipped tag, when we last asked GitHub, and the version this app last ran as.
 */
class UpdateStore(context: Context) {
    private val store = context.applicationContext.updateStore
    private val json = Json { ignoreUnknownKeys = true }

    private object K {
        val offer = stringPreferencesKey("offer")
        val skipped = stringPreferencesKey("skipped_tag")
        val checkedAt = longPreferencesKey("checked_at")
        val lastRun = stringPreferencesKey("last_run_version")
        val source = stringPreferencesKey("debug_source")
    }

    class Saved(val offer: UpdateOffer?, val skippedTag: String?, val checkedAt: Long, val lastRun: String?, val source: String?)

    suspend fun load(): Saved {
        val p = store.data.first()
        return Saved(
            offer = p[K.offer]?.let { runCatching { json.decodeFromString(UpdateOffer.serializer(), it) }.getOrNull() },
            skippedTag = p[K.skipped],
            checkedAt = p[K.checkedAt] ?: 0,
            lastRun = p[K.lastRun],
            source = p[K.source]?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun saveCheck(offer: UpdateOffer?, checkedAt: Long) = store.edit {
        if (offer != null) it[K.offer] = json.encodeToString(UpdateOffer.serializer(), offer) else it.remove(K.offer)
        it[K.checkedAt] = checkedAt
    }

    suspend fun clearOffer() = store.edit { it.remove(K.offer) }
    suspend fun setSkipped(tag: String) = store.edit { it[K.skipped] = tag }
    suspend fun setLastRun(v: String) = store.edit { it[K.lastRun] = v }
    suspend fun setSource(url: String?) = store.edit { if (url.isNullOrBlank()) it.remove(K.source) else it[K.source] = url }
}
