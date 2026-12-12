package com.trydent.files.core.cloud.oauth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.cloudStore by preferencesDataStore("cloud-keys")

/**
 * The OAuth client id of each provider: the one built in (cloud.properties) if there is one,
 * otherwise the one the user pasted in the app.
 */
class CloudKeys(private val context: Context, scope: CoroutineScope) {
    private val _stored = MutableStateFlow<Map<CloudKind, String>>(emptyMap())
    /** What the user pasted, per provider. */
    val stored: StateFlow<Map<CloudKind, String>> = _stored.asStateFlow()

    init {
        scope.launch {
            context.cloudStore.data.collect { p ->
                _stored.value = CloudKind.entries.mapNotNull { k -> p[pref(k)]?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
            }
        }
    }

    suspend fun clientId(kind: CloudKind): String =
        kind.builtInId.ifBlank { context.cloudStore.data.first()[pref(kind)].orEmpty() }

    /** The app has no built-in id for [kind], so the user's own is used and can be changed. */
    fun isInApp(kind: CloudKind) = kind.builtInId.isBlank()

    suspend fun set(kind: CloudKind, value: String) {
        context.cloudStore.edit { it[pref(kind)] = value.trim() }
    }

    private fun pref(kind: CloudKind) = stringPreferencesKey("client-${kind.key}")
}
