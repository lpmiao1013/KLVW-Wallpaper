package com.klvw.wallpaper.preset

import org.json.JSONObject

/** One scene-preset configuration (home + lock). Slot ids are 1..[SLOT_COUNT]. */
data class PresetSlotConfig(
    val homeUri: String? = null,
    val homeIsVideo: Boolean = false,
    val homeSource: String = "file",
    val lockUri: String? = null,
    val lockIsVideo: Boolean = false,
    val lockSource: String = "file"
) {
    fun isEmpty(): Boolean =
        homeUri.isNullOrBlank() && lockUri.isNullOrBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("homeUri", homeUri ?: JSONObject.NULL)
        put("homeIsVideo", homeIsVideo)
        put("homeSource", homeSource.ifBlank { "file" })
        put("lockUri", lockUri ?: JSONObject.NULL)
        put("lockIsVideo", lockIsVideo)
        put("lockSource", lockSource.ifBlank { "file" })
    }

    companion object {
        const val SLOT_COUNT = 3
        val SLOT_IDS: IntRange = 1..SLOT_COUNT

        fun normalizeSlot(slot: Int): Int =
            if (slot in SLOT_IDS) slot else 1

        fun fromJson(o: JSONObject?): PresetSlotConfig {
            if (o == null) return PresetSlotConfig()
            fun strOrNull(key: String): String? =
                if (o.isNull(key)) null
                else o.optString(key).takeIf { it.isNotBlank() && it != "null" }
            return PresetSlotConfig(
                homeUri = strOrNull("homeUri"),
                homeIsVideo = o.optBoolean("homeIsVideo", false),
                homeSource = o.optString("homeSource", "file").ifBlank { "file" },
                lockUri = strOrNull("lockUri"),
                lockIsVideo = o.optBoolean("lockIsVideo", false),
                lockSource = o.optString("lockSource", "file").ifBlank { "file" }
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
