package com.draftbench.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Feature 45 — saved tool settings.
 *
 * Presets are stored as opaque key/value maps against a tool id. Keeping the
 * store generic means a tool can add a setting without a migration, and an old
 * preset missing that key simply falls back to the tool's default.
 */
object PresetStore {

    private const val FILE_NAME = "presets.json"

    data class Preset(
        val id: String,
        val tool: String,
        val name: String,
        val values: Map<String, String>,
        val createdAt: Long,
    )

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun all(context: Context): List<Preset> = runCatching {
        val source = file(context)
        if (!source.exists()) return emptyList()
        val array = JSONArray(source.readText())
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val values = item.getJSONObject("values")
            Preset(
                id = item.getString("id"),
                tool = item.getString("tool"),
                name = item.getString("name"),
                values = values.keys().asSequence().associateWith { values.getString(it) },
                createdAt = item.optLong("at"),
            )
        }.sortedByDescending { it.createdAt }
    }.getOrDefault(emptyList())

    fun forTool(context: Context, tool: String): List<Preset> =
        all(context).filter { it.tool == tool }

    @Synchronized
    fun save(context: Context, tool: String, name: String, values: Map<String, String>): Preset {
        val preset = Preset(
            id = java.util.UUID.randomUUID().toString(),
            tool = tool,
            name = name.trim().ifBlank { "Untitled" },
            values = values,
            createdAt = System.currentTimeMillis(),
        )
        // Replacing by name keeps "save" idempotent from the user's point of view:
        // saving twice with the same name updates rather than duplicating.
        val others = all(context).filterNot { it.tool == tool && it.name == preset.name }
        write(context, others + preset)
        return preset
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        write(context, all(context).filterNot { it.id == id })
    }

    private fun write(context: Context, presets: List<Preset>) {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("tool", preset.tool)
                    put("name", preset.name)
                    put("at", preset.createdAt)
                    put(
                        "values",
                        JSONObject().apply { preset.values.forEach { (k, v) -> put(k, v) } },
                    )
                },
            )
        }
        file(context).writeText(array.toString())
    }
}
