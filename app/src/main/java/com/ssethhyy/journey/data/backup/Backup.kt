/*
 * Feature Module: Data / Backup
 * File: Backup.kt
 * Description: Back up everything you've set up in Journey to one file, and restore it (on a new phone, say).
 *
 * The file holds every saved store: settings, favourites, places, commutes, the For You layout, your mykis and fares.
 * Each value is written with its type, so it's restored exactly as it was. API keys and tokens never go into the file
 * (the PTV, Mapbox and Open Data ones in Settings, and your own weather keys in the For You layout); restoring keeps
 * the ones already on the phone.
 */

package com.ssethhyy.journey.data.backup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.ssethhyy.journey.data.foryou.ForYouLayout
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** The backup file: reading and writing it, with no Android in the way so it can be tested. */
object BackupCodec {
    const val FORMAT = 1
    private const val APP = "Journey"

    /** Settings that are keys or tokens: they stay on the phone. */
    val SECRET_KEYS: Map<String, Set<String>> = mapOf(
        "journey_settings" to setOf("ptv_dev_id", "ptv_api_key", "mapbox_token", "open_data_key"),
    )

    fun isSecret(store: String, key: String): Boolean = SECRET_KEYS[store]?.contains(key) == true

    /** [stores] (store name → key → value) as the backup file's text, with secrets left out. */
    fun encode(stores: Map<String, Map<String, Any>>, appVersion: String, exportedAtMillis: Long): String {
        val json = buildJsonObject {
            put("app", APP)
            put("format", FORMAT)
            put("appVersion", appVersion)
            put("exportedAt", exportedAtMillis)
            put("stores", buildJsonObject {
                stores.toSortedMap().forEach { (store, values) ->
                    put(store, buildJsonObject {
                        values.toSortedMap().forEach { (key, value) ->
                            if (!isSecret(store, key)) typed(value)?.let { put(key, it) }
                        }
                    })
                }
            })
        }
        return pretty.encodeToString(JsonObject.serializer(), json)
    }

    /** The stores in a backup file. Throws [IllegalArgumentException] when it isn't one Journey can read. */
    fun decode(raw: String): Map<String, Map<String, Any>> {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException("That file isn't a Journey backup")
        require(root["app"]?.jsonPrimitive?.content == APP) { "That file isn't a Journey backup" }
        val format = root["format"]?.jsonPrimitive?.int ?: 0
        require(format in 1..FORMAT) { "This backup is from a newer version of Journey" }
        val stores = root["stores"]?.jsonObject ?: return emptyMap()
        return stores.mapValues { (store, values) ->
            values.jsonObject.mapNotNull { (key, entry) ->
                if (isSecret(store, key)) null else untyped(entry.jsonObject)?.let { key to it }
            }.toMap()
        }
    }

    private val pretty = Json { prettyPrint = true }

    private fun typed(value: Any): JsonObject? {
        val (type, json) = when (value) {
            is Boolean -> "Boolean" to JsonPrimitive(value)
            is Int -> "Int" to JsonPrimitive(value)
            is Long -> "Long" to JsonPrimitive(value)
            is Float -> "Float" to JsonPrimitive(value)
            is Double -> "Double" to JsonPrimitive(value)
            is String -> "String" to JsonPrimitive(value)
            is Set<*> -> "StringSet" to JsonArray(value.filterIsInstance<String>().sorted().map(::JsonPrimitive))
            else -> return null
        }
        return buildJsonObject {
            put("type", type)
            put("value", json)
        }
    }

    private fun untyped(entry: JsonObject): Any? {
        val value = entry["value"] ?: return null
        return runCatching {
            when (entry["type"]?.jsonPrimitive?.content) {
                "Boolean" -> value.jsonPrimitive.boolean
                "Int" -> value.jsonPrimitive.int
                "Long" -> value.jsonPrimitive.long
                "Float" -> value.jsonPrimitive.float
                "Double" -> value.jsonPrimitive.double
                "String" -> value.jsonPrimitive.content
                "StringSet" -> value.jsonArray.map { it.jsonPrimitive.content }.toSet()
                else -> null
            }
        }.getOrNull()
    }

    /** The For You layout without your own weather keys, for the file. */
    fun layoutWithoutKeys(raw: String): String =
        ForYouLayout.decode(raw)?.let { ForYouLayout.encode(it.copy(greeting = it.greeting.copy(keys = emptyMap()))) } ?: raw

    /** A restored For You layout, keeping the weather keys already on the phone. */
    fun layoutKeepingKeys(restored: String, current: String?): String {
        val layout = ForYouLayout.decode(restored) ?: return restored
        val keys = current?.let(ForYouLayout::decode)?.greeting?.keys.orEmpty()
        return ForYouLayout.encode(layout.copy(greeting = layout.greeting.copy(keys = keys)))
    }
}

/** Backs up and restores the app's stores (named as they're saved on the phone). */
class BackupManager(private val stores: Map<String, DataStore<Preferences>>, private val appVersion: String) {
    private val layoutStore = "for_you"
    private val layoutKey = "layout"

    suspend fun export(nowMillis: Long = System.currentTimeMillis()): String {
        val values = stores.mapValues { (name, store) ->
            store.data.first().asMap().mapKeys { it.key.name }.mapValues { (key, value) ->
                if (name == layoutStore && key == layoutKey && value is String) BackupCodec.layoutWithoutKeys(value) else value
            }
        }
        return BackupCodec.encode(values, appVersion, nowMillis)
    }

    /** Replaces what's saved with the backup in [raw] (keys and tokens stay as they are). Returns how many stores. */
    suspend fun restore(raw: String): Int {
        val backup = BackupCodec.decode(raw)
        var restored = 0
        backup.forEach { (name, values) ->
            val store = stores[name] ?: return@forEach
            store.edit { prefs ->
                val currentLayout = if (name == layoutStore) prefs[stringPreferencesKey(layoutKey)] else null
                prefs.asMap().keys.filterNot { BackupCodec.isSecret(name, it.name) }.forEach { prefs.remove(it) }
                values.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> prefs[booleanPreferencesKey(key)] = value
                        is Int -> prefs[intPreferencesKey(key)] = value
                        is Long -> prefs[longPreferencesKey(key)] = value
                        is Float -> prefs[floatPreferencesKey(key)] = value
                        is Double -> prefs[doublePreferencesKey(key)] = value
                        is String -> prefs[stringPreferencesKey(key)] =
                            if (name == layoutStore && key == layoutKey) BackupCodec.layoutKeepingKeys(value, currentLayout) else value
                        is Set<*> -> prefs[stringSetPreferencesKey(key)] = value.filterIsInstance<String>().toSet()
                    }
                }
            }
            restored++
        }
        return restored
    }
}
