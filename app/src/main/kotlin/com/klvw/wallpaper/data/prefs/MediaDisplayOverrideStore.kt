package com.klvw.wallpaper.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import com.klvw.wallpaper.service.renderer.WallpaperLayout
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mediaDisplayOverrideStore: DataStore<Preferences> by preferencesDataStore(
    name = "klvw_media_display_overrides"
)

/**
 * Per-file display overrides. Null fields mean "follow global".
 *
 * [scaleMode]: [WallpaperScaleMode.prefValue]
 * [rotateMode]: `off` | `90` | `180` | `270` (fixed clockwise); null = global auto-rotate
 * [playOnce]: video only — true/false overrides global "播完切换"; null = follow global
 */
data class MediaDisplayOverride(
    val scaleMode: String? = null,
    val rotateMode: String? = null,
    val playOnce: Boolean? = null
)

/**
 * URI-keyed overrides for wallpaper display.
 * Resolution: per-file override > global. Missing override keeps existing global behavior.
 */
@Singleton
class MediaDisplayOverrideStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val key = stringPreferencesKey("overrides_json")

    val overrides: Flow<Map<String, MediaDisplayOverride>> =
        context.mediaDisplayOverrideStore.data
            .map { prefs -> parse(prefs[key].orEmpty()) }
            .distinctUntilChanged()

    suspend fun setScaleMode(fileUri: String, scaleMode: String?) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            val normalized = scaleMode
                ?.takeIf { it.isNotBlank() }
                ?.let { WallpaperScaleMode.fromPref(it).prefValue }
            val next = (map[fileUri] ?: MediaDisplayOverride()).copy(scaleMode = normalized)
            if (next.isEmpty()) map.remove(fileUri) else map[fileUri] = next
            prefs[key] = encode(map)
        }
    }

    /** [rotateMode]: null/blank = global; `off`|`90`|`180`|`270`. */
    suspend fun setRotateMode(fileUri: String, rotateMode: String?) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            val normalized = normalizeRotateMode(rotateMode)
            val next = (map[fileUri] ?: MediaDisplayOverride()).copy(rotateMode = normalized)
            if (next.isEmpty()) map.remove(fileUri) else map[fileUri] = next
            prefs[key] = encode(map)
        }
    }

    /** [playOnce]: null = follow global; true/false = force. */
    suspend fun setPlayOnce(fileUri: String, playOnce: Boolean?) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            val next = (map[fileUri] ?: MediaDisplayOverride()).copy(playOnce = playOnce)
            if (next.isEmpty()) map.remove(fileUri) else map[fileUri] = next
            prefs[key] = encode(map)
        }
    }

    suspend fun remove(fileUri: String) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            if (map.remove(fileUri) != null) {
                prefs[key] = encode(map)
            }
        }
    }

    companion object {
        const val ROTATE_OFF = "off"
        const val ROTATE_90 = "90"
        const val ROTATE_180 = "180"
        const val ROTATE_270 = "270"

        fun normalizeRotateMode(value: String?): String? {
            val v = value?.trim()?.lowercase() ?: return null
            return when (v) {
                ROTATE_OFF, ROTATE_90, ROTATE_180, ROTATE_270 -> v
                else -> null
            }
        }

        fun resolveScalePref(
            fileUri: String?,
            globalScale: String,
            overrides: Map<String, MediaDisplayOverride>
        ): String {
            if (fileUri.isNullOrBlank()) return globalScale
            // Grid collage is already laid out per-cell; never stretch the composite
            // (Surface vs metrics mismatch + stale "stretch" overrides caused intermittent deformation).
            if (fileUri.contains("grid_collage")) return "fill"
            val override = overrides[fileUri]?.scaleMode?.takeIf { it.isNotBlank() } ?: return globalScale
            return WallpaperScaleMode.fromPref(override).prefValue
        }

        /**
         * Final clockwise degrees to apply (0 / 90 / 180 / 270).
         * - override off → 0
         * - override 90/180/270 → fixed CW
         * - else global auto: mismatch → 90 CW or 270 CW (legacy CCW)
         */
        fun resolveRotateDegreesCw(
            rotateOverride: String?,
            srcW: Int,
            srcH: Int,
            screenW: Int,
            screenH: Int,
            globalEnabled: Boolean,
            globalCw: Boolean
        ): Int {
            when (normalizeRotateMode(rotateOverride)) {
                ROTATE_OFF -> return 0
                ROTATE_90 -> return 90
                ROTATE_180 -> return 180
                ROTATE_270 -> return 270
            }
            if (!WallpaperLayout.shouldAutoRotate(srcW, srcH, screenW, screenH, globalEnabled)) {
                return 0
            }
            return if (globalCw) 90 else 270
        }

        fun rotateOverrideOf(
            fileUri: String?,
            overrides: Map<String, MediaDisplayOverride>
        ): String? {
            if (fileUri.isNullOrBlank()) return null
            return normalizeRotateMode(overrides[fileUri]?.rotateMode)
        }

        fun playOnceOverrideOf(
            fileUri: String?,
            overrides: Map<String, MediaDisplayOverride>
        ): Boolean? {
            if (fileUri.isNullOrBlank()) return null
            return overrides[fileUri]?.playOnce
        }

        /** Per-file override > global. */
        fun resolvePlayOnce(
            fileUri: String?,
            globalPlayOnce: Boolean,
            overrides: Map<String, MediaDisplayOverride>
        ): Boolean {
            val ov = playOnceOverrideOf(fileUri, overrides)
            return ov ?: globalPlayOnce
        }
    }

    private fun MediaDisplayOverride.isEmpty(): Boolean =
        scaleMode.isNullOrBlank() && rotateMode.isNullOrBlank() && playOnce == null

    private fun parse(json: String): Map<String, MediaDisplayOverride> {
        if (json.isBlank()) return emptyMap()
        return try {
            val root = JSONObject(json)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val uri = keys.next()
                    val o = root.optJSONObject(uri) ?: continue
                    val scale = o.optString("scale").takeIf { it.isNotBlank() }
                    val rotate = normalizeRotateMode(o.optString("rotate").takeIf { it.isNotBlank() })
                    val playOnce = if (o.has("playOnce") && !o.isNull("playOnce")) {
                        o.optBoolean("playOnce")
                    } else null
                    if (scale != null || rotate != null || playOnce != null) {
                        put(
                            uri,
                            MediaDisplayOverride(
                                scaleMode = scale,
                                rotateMode = rotate,
                                playOnce = playOnce
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun encode(map: Map<String, MediaDisplayOverride>): String {
        val root = JSONObject()
        map.forEach { (uri, ov) ->
            if (ov.isEmpty()) return@forEach
            val o = JSONObject()
            ov.scaleMode?.takeIf { it.isNotBlank() }?.let { o.put("scale", it) }
            ov.rotateMode?.takeIf { it.isNotBlank() }?.let { o.put("rotate", it) }
            ov.playOnce?.let { o.put("playOnce", it) }
            if (o.length() > 0) root.put(uri, o)
        }
        return root.toString()
    }
}
