package com.qsstudio.app.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Local store & portable JSON serializer for user-built QS Studio presets.
 * Pure Android / org.json (zero external dependencies).
 */
data class CustomPreset(
    val id: String,
    val name: String,
    val author: String = "",
    val description: String = "",
    val configJson: String,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toShareJson(): String = JSONObject().apply {
        put("format", FORMAT_TAG)
        put("version", FORMAT_VERSION)
        put("name", name)
        if (author.isNotBlank()) put("author", author)
        if (description.isNotBlank()) put("description", description)
        put("createdAtMs", createdAtMs)
        put("config", JSONObject(configJson))
    }.toString(2)

    fun toConfigOrNull(): QsConfig? = QsConfig.fromJsonOrNull(configJson)

    companion object {
        const val FORMAT_TAG = "qs_studio_preset"
        const val FORMAT_VERSION = 1

        fun fromStorageJson(obj: JSONObject): CustomPreset? = runCatching {
            val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
            val name = obj.optString("name").trim()
            if (name.isEmpty()) return null
            val cfgRaw = obj.optString("configJson")
            if (cfgRaw.isBlank() || QsConfig.fromJsonOrNull(cfgRaw) == null) return null
            CustomPreset(
                id = id,
                name = name,
                author = obj.optString("author").trim(),
                description = obj.optString("description").trim(),
                configJson = cfgRaw,
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
            )
        }.getOrNull()

        /**
         * Parses either a portable QS Studio preset bundle (with metadata)
         * or a raw QsConfig JSON exported from Backup.
         */
        fun parseImport(raw: String, fallbackName: String = "Imported preset"): CustomPreset? = runCatching {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val obj = JSONObject(trimmed)
            if (obj.optString("format") == FORMAT_TAG && obj.has("config")) {
                val cfgObj = obj.getJSONObject("config")
                val cfgJson = cfgObj.toString()
                if (QsConfig.fromJsonOrNull(cfgJson) == null) return null
                val name = obj.optString("name").trim().ifBlank { fallbackName }
                CustomPreset(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    author = obj.optString("author").trim(),
                    description = obj.optString("description").trim(),
                    configJson = cfgJson
                )
            } else {
                if (QsConfig.fromJsonOrNull(trimmed) == null) return null
                CustomPreset(
                    id = UUID.randomUUID().toString(),
                    name = fallbackName,
                    author = "",
                    description = "Imported from config JSON",
                    configJson = trimmed
                )
            }
        }.getOrNull()
    }
}

object PresetStore {
    private const val PREFS_NAME = "qs_studio_presets"
    private const val KEY_LIST = "custom_presets_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(context: Context): List<CustomPreset> = runCatching {
        val raw = prefs(context).getString(KEY_LIST, null) ?: return emptyList()
        val arr = JSONArray(raw)
        val out = mutableListOf<CustomPreset>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { obj ->
                CustomPreset.fromStorageJson(obj)?.let(out::add)
            }
        }
        out.sortedByDescending { it.createdAtMs }
    }.getOrDefault(emptyList())

    private fun persist(context: Context, list: List<CustomPreset>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("author", p.author)
                put("description", p.description)
                put("configJson", p.configJson)
                put("createdAtMs", p.createdAtMs)
            })
        }
        prefs(context).edit().putString(KEY_LIST, arr.toString()).apply()
    }

    fun save(
        context: Context,
        name: String,
        author: String,
        description: String,
        config: QsConfig
    ): CustomPreset {
        val preset = CustomPreset(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            author = author.trim(),
            description = description.trim(),
            configJson = config.toJson()
        )
        val next = listOf(preset) + loadAll(context)
        persist(context, next)
        return preset
    }

    fun addImported(context: Context, preset: CustomPreset): CustomPreset {
        val next = listOf(preset) + loadAll(context)
        persist(context, next)
        return preset
    }

    fun rename(context: Context, id: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty()) return false
        val current = loadAll(context)
        if (current.none { it.id == id }) return false
        val next = current.map { if (it.id == id) it.copy(name = clean) else it }
        persist(context, next)
        return true
    }

    fun delete(context: Context, id: String) {
        val next = loadAll(context).filterNot { it.id == id }
        persist(context, next)
    }
}
