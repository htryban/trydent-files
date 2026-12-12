package com.trydent.files.core.settings

import android.content.Context
import android.net.Uri
import com.trydent.files.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a settings file holds, shown before it's imported. */
data class BackupSummary(
    val exportedAt: Long?,
    val appVersion: String?,
    val settings: Int,
    val folderSorts: Int,
    val connections: Int,
    val defaultApps: Int,
    val customCategories: Int,
)

/**
 * Settings export and import, like Hide My Applist's backup: one JSON file the user saves anywhere
 * and restores from on this or another phone. Extra sections (network connections) plug in
 * through [Section].
 */
class SettingsBackup(
    private val context: Context,
    private val settings: SettingsRepository,
    private val folderSort: FolderSortStore,
    private val sections: List<Section> = emptyList(),
) {
    /** Another part of the app that saves its own data in the file (without secrets). */
    interface Section {
        val key: String
        suspend fun export(): JsonElement?
        suspend fun import(value: JsonElement)
        fun count(value: JsonElement): Int = (value as? JsonArray)?.size ?: 0
    }

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun fileName(): String = "trydent-files-settings-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json"

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        val values = settings.snapshot().filterKeys { it !in DEVICE_ONLY }
        val doc = buildJsonObject {
            put("app", "Trydent Files")
            put("package", context.packageName)
            put("format", FORMAT)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("exportedAt", System.currentTimeMillis())
            put("settings", JsonObject(values.mapNotNull { (k, v) -> encode(v)?.let { k to it } }.toMap()))
            put("folderSort", JsonObject(folderSort.snapshot().mapValues { JsonPrimitive(it.value) }))
            for (s in sections) s.export()?.let { put(s.key, it) }
        }
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Couldn't write the file")
        out.use { it.write(json.encodeToString(JsonObject.serializer(), doc).toByteArray()) }
    }

    /** Reads a file and says what's in it; throws with a readable message if it isn't a settings file. */
    suspend fun read(uri: Uri): Pair<JsonObject, BackupSummary> = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: throw java.io.IOException("Couldn't read the file")
        val doc = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (doc == null || doc["package"]?.jsonPrimitive?.contentOrNull != context.packageName || doc["settings"] !is JsonObject) {
            throw IllegalArgumentException("This isn't a Trydent Files settings file")
        }
        val format = doc["format"]?.jsonPrimitive?.intOrNull ?: 0
        if (format > FORMAT) throw IllegalArgumentException("This file is from a newer version of Trydent Files: update the app first")
        val s = doc["settings"]!!.jsonObject
        val defaultApps = s["default_apps"]?.let { decode(it) as? String }
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject.size }.getOrNull() } ?: 0
        val custom = s["custom_categories"]?.let { decode(it) as? String }
            ?.let { runCatching { json.parseToJsonElement(it).jsonArray.size }.getOrNull() } ?: 0
        doc to BackupSummary(
            exportedAt = doc["exportedAt"]?.jsonPrimitive?.longOrNull,
            appVersion = doc["appVersion"]?.jsonPrimitive?.contentOrNull,
            settings = s.size,
            folderSorts = (doc["folderSort"] as? JsonObject)?.size ?: 0,
            connections = sections.firstOrNull { it.key == "network" }?.let { sec -> doc[sec.key]?.let(sec::count) } ?: 0,
            defaultApps = defaultApps,
            customCategories = custom,
        )
    }

    /** Replaces the current settings with the file's (device-only ones, like the root grant, stay). */
    suspend fun import(doc: JsonObject) {
        val values = doc["settings"]!!.jsonObject.mapNotNull { (k, v) -> decode(v)?.let { k to it } }.toMap()
        settings.restore(values, keep = DEVICE_ONLY)
        (doc["folderSort"] as? JsonObject)?.let { fs ->
            folderSort.restore(fs.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap())
        }
        for (s in sections) doc[s.key]?.let { s.import(it) }
    }

    /** Values keep their DataStore type: {"b": true}, {"s": "…"}, {"i": 1}, {"l": 1}, {"f": 1.0}, {"d": 1.0}, {"ss": […]}. */
    private fun encode(v: Any): JsonElement? = when (v) {
        is Boolean -> buildJsonObject { put("b", v) }
        is String -> buildJsonObject { put("s", v) }
        is Int -> buildJsonObject { put("i", v) }
        is Long -> buildJsonObject { put("l", v) }
        is Float -> buildJsonObject { put("f", v) }
        is Double -> buildJsonObject { put("d", v) }
        is Set<*> -> buildJsonObject { put("ss", JsonArray(v.filterIsInstance<String>().map(::JsonPrimitive))) }
        else -> null
    }

    private fun decode(e: JsonElement): Any? {
        val o = e as? JsonObject ?: return null
        val (type, value) = o.entries.singleOrNull() ?: return null
        return when (type) {
            "b" -> value.jsonPrimitive.booleanOrNull
            "s" -> value.jsonPrimitive.contentOrNull
            "i" -> value.jsonPrimitive.intOrNull
            "l" -> value.jsonPrimitive.longOrNull
            "f" -> value.jsonPrimitive.doubleOrNull?.toFloat()
            "d" -> value.jsonPrimitive.doubleOrNull
            "ss" -> (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet()
            else -> null
        }
    }

    companion object {
        const val FORMAT = 1
        /** Tied to this phone, or private: never exported, and kept when importing. */
        val DEVICE_ONLY = setOf("root_enabled", "linked_manager", "recent_searches")
    }
}
