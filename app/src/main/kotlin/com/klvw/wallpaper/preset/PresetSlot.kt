package com.klvw.wallpaper.preset

import com.klvw.wallpaper.data.model.ImageGrid
import org.json.JSONObject

/** One scene-preset configuration (home + lock). Slot ids are 1..[SLOT_COUNT]. */
data class PresetSlotConfig(
    val homeUri: String? = null,
    val homeIsVideo: Boolean = false,
    val homeSource: String = "file",
    /**
     * Per-screen grid override while this preset is active (priority above global):
     * null = follow global image/video grid; true = force on (auto if global off);
     * false = force off.
     */
    val homeGridEnabled: Boolean? = null,
    val lockUri: String? = null,
    val lockIsVideo: Boolean = false,
    val lockSource: String = "file",
    val lockGridEnabled: Boolean? = null
) {
    fun isEmpty(): Boolean =
        homeUri.isNullOrBlank() && lockUri.isNullOrBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("homeUri", homeUri ?: JSONObject.NULL)
        put("homeIsVideo", homeIsVideo)
        put("homeSource", homeSource.ifBlank { "file" })
        if (homeGridEnabled == null) put("homeGridEnabled", JSONObject.NULL)
        else put("homeGridEnabled", homeGridEnabled)
        put("lockUri", lockUri ?: JSONObject.NULL)
        put("lockIsVideo", lockIsVideo)
        put("lockSource", lockSource.ifBlank { "file" })
        if (lockGridEnabled == null) put("lockGridEnabled", JSONObject.NULL)
        else put("lockGridEnabled", lockGridEnabled)
    }

    companion object {
        const val SLOT_COUNT = 3
        val SLOT_IDS: IntRange = 1..SLOT_COUNT

        fun normalizeSlot(slot: Int): Int =
            if (slot in SLOT_IDS) slot else 1

        /**
         * Resolve effective grid mode: preset override (when non-null) wins over [globalMode].
         */
        fun effectiveGridMode(globalMode: String, presetOverride: Boolean?): String {
            val global = ImageGrid.normalizeMode(globalMode)
            return when (presetOverride) {
                false -> ImageGrid.MODE_OFF
                true -> if (ImageGrid.isEnabled(global)) global else ImageGrid.MODE_AUTO
                null -> global
            }
        }

        fun fromJson(o: JSONObject?): PresetSlotConfig {
            if (o == null) return PresetSlotConfig()
            fun strOrNull(key: String): String? =
                if (o.isNull(key)) null
                else o.optString(key).takeIf { it.isNotBlank() && it != "null" }
            fun boolOrNull(key: String): Boolean? =
                if (!o.has(key) || o.isNull(key)) null else o.optBoolean(key)
            return PresetSlotConfig(
                homeUri = strOrNull("homeUri"),
                homeIsVideo = o.optBoolean("homeIsVideo", false),
                homeSource = o.optString("homeSource", "file").ifBlank { "file" },
                homeGridEnabled = boolOrNull("homeGridEnabled"),
                lockUri = strOrNull("lockUri"),
                lockIsVideo = o.optBoolean("lockIsVideo", false),
                lockSource = o.optString("lockSource", "file").ifBlank { "file" },
                lockGridEnabled = boolOrNull("lockGridEnabled")
            )
        }

        fun emptyMap(): Map<Int, PresetSlotConfig> =
            SLOT_IDS.associateWith { PresetSlotConfig() }

        fun encode(map: Map<Int, PresetSlotConfig>): String {
            val root = JSONObject()
            SLOT_IDS.forEach { id ->
                root.put(id.toString(), (map[id] ?: PresetSlotConfig()).toJson())
            }
            return root.toString()
        }

        fun decode(json: String?): Map<Int, PresetSlotConfig> {
            if (json.isNullOrBlank()) return emptyMap()
            return try {
                val root = JSONObject(json)
                SLOT_IDS.associateWith { id ->
                    fromJson(root.optJSONObject(id.toString()))
                }
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }
}
